"""TCP relay between OnyxDrive's wireless proxy (phone) and Google's Desktop Head Unit (PC).

Both sides connect as TCP clients during local PC simulation without a physical car:
  Phone (127.0.0.1:5000) --[adb reverse]--> PC (:5000)  <=>  dhu_relay.py  <=>  PC (:5277) <-- desktop-head-unit.exe

Setup:
  1. Run: adb reverse tcp:5000 tcp:5000
     (Do NOT run `adb forward tcp:5277`; this relay owns PC port 5277.)
  2. Start this script: python tools/dhu_relay.py
  3. Start desktop-head-unit.exe -c tools/dhu_configs/mylink3_8inch_720p60.ini
  4. In the OnyxDrive app, tap "Iniciar Sessao de Teste DHU (127.0.0.1:5000)".

Adapted from refs/aa-proxy-wireless/tools/dhu_relay.py for Python 3.10+ with
structured logging and clean Ctrl+C shutdown on Windows.
"""

from __future__ import annotations

import argparse
import datetime as dt
import select
import socket
import sys
import threading


BUFFER_SIZE = 65536
SELECT_TIMEOUT_SEC = 0.5


def log(message: str) -> None:
    """Write a timestamped log line to stdout."""
    now = dt.datetime.now().strftime("%H:%M:%S")
    print(f"[{now}] [dhu-relay] {message}", flush=True)


def create_listener(host: str, port: int) -> socket.socket:
    """Bind and listen on a local TCP port."""
    sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    sock.bind((host, port))
    sock.listen(1)
    return sock


def close_quietly(sock: socket.socket) -> None:
    """Close a socket, ignoring already-closed errors."""
    try:
        sock.close()
    except OSError:
        pass


def shutdown_quietly(sock: socket.socket) -> None:
    """Shut down both halves of a socket, ignoring transport errors."""
    try:
        sock.shutdown(socket.SHUT_RDWR)
    except OSError:
        pass


def pair_clients(
    listeners: dict[str, socket.socket],
) -> tuple[dict[str, socket.socket], dict[str, bytes]]:
    """Accept one live connection from each side and buffer early bytes while waiting.

    Waiting sockets are read into a buffer rather than peeked: if a side sends data
    and disconnects before its peer arrives (for example, a DHU exiting after its
    version probe), it is discarded immediately so a dead socket is never paired.
    """
    conns: dict[str, socket.socket] = {}
    early_data: dict[str, bytes] = {}
    try:
        while len(conns) < len(listeners):
            watch = list(listeners.values()) + list(conns.values())
            ready, _, _ = select.select(watch, [], [], SELECT_TIMEOUT_SEC)
            for sock in ready:
                listener_key = next(
                    (k for k, listener in listeners.items() if listener is sock),
                    None,
                )
                if listener_key is not None:
                    client, addr = sock.accept()
                    client.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                    log(f"{listener_key} connected from {addr[0]}:{addr[1]}")
                    if listener_key in conns:
                        log(f"{listener_key} replaced by a newer connection")
                        close_quietly(conns[listener_key])
                    conns[listener_key] = client
                    early_data[listener_key] = b""
                    continue

                conn_key = next(
                    (k for k, conn in conns.items() if conn is sock),
                    None,
                )
                if conn_key is None:
                    continue

                try:
                    chunk = sock.recv(BUFFER_SIZE)
                except OSError:
                    chunk = b""

                if chunk:
                    early_data[conn_key] += chunk
                else:
                    log(f"{conn_key} closed while waiting for peer; awaiting reconnect")
                    close_quietly(sock)
                    del conns[conn_key]
                    del early_data[conn_key]
        return conns, early_data
    except BaseException:
        for sock in conns.values():
            close_quietly(sock)
        raise


def pipe_stream(
    src: socket.socket,
    dst: socket.socket,
    label: str,
    done: threading.Event,
) -> None:
    """Forward raw bytes from src to dst until EOF or error."""
    total_bytes = 0
    try:
        while True:
            chunk = src.recv(BUFFER_SIZE)
            if not chunk:
                break
            total_bytes += len(chunk)
            dst.sendall(chunk)
    except OSError as exc:
        if not done.is_set():
            log(f"{label}: socket error: {exc}")
    finally:
        log(f"{label}: closed after {total_bytes} bytes")
        first = not done.is_set()
        done.set()
        if first:
            shutdown_quietly(src)
            shutdown_quietly(dst)


def parse_args(argv: list[str]) -> argparse.Namespace:
    """Parse CLI flags (with optional positional ports for backwards compatibility)."""
    parser = argparse.ArgumentParser(
        description="Relay TCP traffic between OnyxDrive proxy (adb reverse) and Google DHU.",
    )
    parser.add_argument(
        "positional_ports",
        nargs="*",
        type=int,
        help="Optional positional [CAR_PORT [DHU_PORT]] (defaults: 5000 5277).",
    )
    parser.add_argument(
        "--host",
        default="127.0.0.1",
        help="Local interface to bind (default: 127.0.0.1).",
    )
    parser.add_argument(
        "--car-port",
        type=int,
        default=None,
        help="TCP port for the phone proxy via adb reverse (default: 5000).",
    )
    parser.add_argument(
        "--dhu-port",
        type=int,
        default=None,
        help="TCP port for desktop-head-unit.exe (default: 5277).",
    )
    args = parser.parse_args(argv)
    if len(args.positional_ports) > 2:
        parser.error("Expected at most 2 positional port arguments: [CAR_PORT [DHU_PORT]]")

    car_port = args.car_port
    if car_port is None:
        car_port = args.positional_ports[0] if len(args.positional_ports) >= 1 else 5000

    dhu_port = args.dhu_port
    if dhu_port is None:
        dhu_port = args.positional_ports[1] if len(args.positional_ports) >= 2 else 5277

    args.car_port = car_port
    args.dhu_port = dhu_port
    return args


def run_relay(host: str, car_port: int, dhu_port: int) -> int:
    """Run the accept/splice loop until interrupted."""
    proxy_listener = create_listener(host, car_port)
    dhu_listener = create_listener(host, dhu_port)
    active_sockets: list[socket.socket] = []

    log(f"listening: phone proxy on {host}:{car_port}, DHU on {host}:{dhu_port}")
    log("waiting for both sides to connect (Ctrl+C to stop)...")

    try:
        while True:
            paired, early = pair_clients({"proxy": proxy_listener, "dhu": dhu_listener})
            proxy_sock = paired["proxy"]
            dhu_sock = paired["dhu"]
            active_sockets = [proxy_sock, dhu_sock]

            log("session paired; starting bidirectional relay")
            try:
                if early["proxy"]:
                    dhu_sock.sendall(early["proxy"])
                if early["dhu"]:
                    proxy_sock.sendall(early["dhu"])
            except OSError as exc:
                log(f"failed to flush early handshake bytes: {exc}")

            done = threading.Event()
            threads = [
                threading.Thread(
                    target=pipe_stream,
                    args=(proxy_sock, dhu_sock, "proxy->dhu", done),
                    daemon=True,
                ),
                threading.Thread(
                    target=pipe_stream,
                    args=(dhu_sock, proxy_sock, "dhu->proxy", done),
                    daemon=True,
                ),
            ]
            for thread in threads:
                thread.start()

            # Poll join with a short timeout so Ctrl+C is responsive on Windows.
            while any(thread.is_alive() for thread in threads):
                for thread in threads:
                    thread.join(timeout=SELECT_TIMEOUT_SEC)

            for sock in active_sockets:
                close_quietly(sock)
            active_sockets = []
            log("session ended; waiting for next connection...")
    except KeyboardInterrupt:
        log("Ctrl+C received; shutting down relay cleanly")
        for sock in active_sockets:
            shutdown_quietly(sock)
            close_quietly(sock)
        return 0
    finally:
        close_quietly(proxy_listener)
        close_quietly(dhu_listener)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(sys.argv[1:] if argv is None else argv)
    try:
        return run_relay(args.host, args.car_port, args.dhu_port)
    except OSError as exc:
        log(f"fatal socket error: {exc}")
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
