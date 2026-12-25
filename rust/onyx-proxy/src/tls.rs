//! In-memory TLS 1.2 session helpers for Android Auto MITM connections (`rustls` + `ring`).
//!
//! Android Auto peers exchange TLS records encapsulated inside channel-0
//! `MESSAGE_ENCAPSULATED_SSL` frames and use self-signed X.509 v1 certificates,
//! so custom permissive peer verifiers and `SingleCertAndKey` resolvers are required.

use crate::Result;
use rustls::client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier};
use rustls::client::Resumption;
use rustls::crypto::{ring, CryptoProvider};
use rustls::server::danger::{ClientCertVerified, ClientCertVerifier};
use rustls::server::NoServerSessionStorage;
use rustls::sign::{CertifiedKey, SingleCertAndKey};
use rustls::version::TLS12;
use rustls::{
    ClientConfig, ClientConnection, Connection, DigitallySignedStruct, DistinguishedName, Error,
    ServerConfig, ServerConnection, SignatureScheme,
};
use rustls_pki_types::pem::PemObject;
use rustls_pki_types::{CertificateDer, PrivateKeyDer, ServerName, UnixTime};
use std::io::{ErrorKind, Read, Write};
use std::path::Path;
use std::sync::Arc;

/// Accepts any peer certificate (AA head units and phones use self-signed X.509 v1 certs).
#[derive(Debug)]
struct AnyCert(Arc<CryptoProvider>);

impl AnyCert {
    fn schemes(&self) -> Vec<SignatureScheme> {
        self.0.signature_verification_algorithms.supported_schemes()
    }
}

impl ServerCertVerifier for AnyCert {
    fn verify_server_cert(
        &self,
        _end_entity: &CertificateDer<'_>,
        _intermediates: &[CertificateDer<'_>],
        _server_name: &ServerName<'_>,
        _ocsp_response: &[u8],
        _now: UnixTime,
    ) -> std::result::Result<ServerCertVerified, Error> {
        Ok(ServerCertVerified::assertion())
    }

    fn verify_tls12_signature(
        &self,
        _message: &[u8],
        _cert: &CertificateDer<'_>,
        _dss: &DigitallySignedStruct,
    ) -> std::result::Result<HandshakeSignatureValid, Error> {
        Ok(HandshakeSignatureValid::assertion())
    }

    fn verify_tls13_signature(
        &self,
        _message: &[u8],
        _cert: &CertificateDer<'_>,
        _dss: &DigitallySignedStruct,
    ) -> std::result::Result<HandshakeSignatureValid, Error> {
        Ok(HandshakeSignatureValid::assertion())
    }

    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
        self.schemes()
    }
}

impl ClientCertVerifier for AnyCert {
    fn root_hint_subjects(&self) -> &[DistinguishedName] {
        &[]
    }

    fn verify_client_cert(
        &self,
        _end_entity: &CertificateDer<'_>,
        _intermediates: &[CertificateDer<'_>],
        _now: UnixTime,
    ) -> std::result::Result<ClientCertVerified, Error> {
        Ok(ClientCertVerified::assertion())
    }

    fn verify_tls12_signature(
        &self,
        _message: &[u8],
        _cert: &CertificateDer<'_>,
        _dss: &DigitallySignedStruct,
    ) -> std::result::Result<HandshakeSignatureValid, Error> {
        Ok(HandshakeSignatureValid::assertion())
    }

    fn verify_tls13_signature(
        &self,
        _message: &[u8],
        _cert: &CertificateDer<'_>,
        _dss: &DigitallySignedStruct,
    ) -> std::result::Result<HandshakeSignatureValid, Error> {
        Ok(HandshakeSignatureValid::assertion())
    }

    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
        self.schemes()
    }
}

fn identity_from_pem(
    provider: &CryptoProvider,
    cert_pem: &[u8],
    key_pem: &[u8],
) -> Result<Arc<SingleCertAndKey>> {
    let cert = CertificateDer::from_pem_slice(cert_pem)
        .map_err(|e| format!("failed to parse cert PEM: {e}"))?;
    let key = PrivateKeyDer::from_pem_slice(key_pem)
        .map_err(|e| format!("failed to parse key PEM: {e}"))?;
    let signing_key = provider.key_provider.load_private_key(key)?;
    Ok(Arc::new(CertifiedKey::new(vec![cert], signing_key).into()))
}

fn identity_from_dir(
    provider: &CryptoProvider,
    dir: &Path,
    prefix: &str,
) -> Result<Arc<SingleCertAndKey>> {
    let cert_path = dir.join(format!("{prefix}_cert.pem"));
    let key_path = dir.join(format!("{prefix}_key.pem"));
    let cert_pem = std::fs::read(&cert_path)
        .map_err(|e| format!("{}: {e}", cert_path.display()))?;
    let key_pem =
        std::fs::read(&key_path).map_err(|e| format!("{}: {e}", key_path.display()))?;
    identity_from_pem(provider, &cert_pem, &key_pem)
}

fn unlimited(conn: impl Into<Connection>) -> Connection {
    let mut conn = conn.into();
    conn.set_buffer_limit(None);
    conn
}

#[allow(deprecated)]
fn crypto_provider() -> Arc<CryptoProvider> {
    // Android Auto uses TLS 1.2 (non-PQ); `ring` compiles cleanly on Windows + Android NDK without Perl/NASM/CMake.
    Arc::new(ring::default_provider())
}

/// Car-facing TLS 1.2 server session (`md_cert.pem` + `md_key.pem`).
pub fn server_from_dir(dir: &Path) -> Result<Connection> {
    let provider = crypto_provider();
    let id = identity_from_dir(&provider, dir, "md")?;
    build_server(provider, id)
}

/// Car-facing TLS 1.2 server session from in-memory PEM slices.
pub fn server_from_pem(cert_pem: &[u8], key_pem: &[u8]) -> Result<Connection> {
    let provider = crypto_provider();
    let id = identity_from_pem(&provider, cert_pem, key_pem)?;
    build_server(provider, id)
}

fn build_server(provider: Arc<CryptoProvider>, id: Arc<SingleCertAndKey>) -> Result<Connection> {
    let mut cfg = ServerConfig::builder_with_provider(provider.clone())
        .with_protocol_versions(&[&TLS12])?
        .with_client_cert_verifier(Arc::new(AnyCert(provider)))
        .with_cert_resolver(id);
    cfg.session_storage = Arc::new(NoServerSessionStorage {});
    Ok(unlimited(ServerConnection::new(Arc::new(cfg))?))
}

/// Phone-facing TLS 1.2 client session (`hu_cert.pem` + `hu_key.pem`).
pub fn client_from_dir(dir: &Path) -> Result<Connection> {
    let provider = crypto_provider();
    let id = identity_from_dir(&provider, dir, "hu")?;
    build_client(provider, id)
}

/// Phone-facing TLS 1.2 client session from in-memory PEM slices.
pub fn client_from_pem(cert_pem: &[u8], key_pem: &[u8]) -> Result<Connection> {
    let provider = crypto_provider();
    let id = identity_from_pem(&provider, cert_pem, key_pem)?;
    build_client(provider, id)
}

fn build_client(provider: Arc<CryptoProvider>, id: Arc<SingleCertAndKey>) -> Result<Connection> {
    let mut cfg = ClientConfig::builder_with_provider(provider.clone())
        .with_protocol_versions(&[&TLS12])?
        .dangerous()
        .with_custom_certificate_verifier(Arc::new(AnyCert(provider)))
        .with_client_cert_resolver(id);
    cfg.resumption = Resumption::disabled();
    Ok(unlimited(ClientConnection::new(
        Arc::new(cfg),
        ServerName::try_from("android.auto")?,
    )?))
}

/// Feeds incoming TLS record bytes and appends decrypted plaintext to `out`.
pub fn read(conn: &mut Connection, mut data: &[u8], out: &mut Vec<u8>) -> Result<()> {
    while !data.is_empty() {
        conn.read_tls(&mut data)?;
        conn.process_new_packets()?;
        if let Err(e) = conn.reader().read_to_end(out) {
            if e.kind() != ErrorKind::WouldBlock {
                return Err(e.into());
            }
        }
    }
    Ok(())
}

/// Encrypts `data` and appends TLS records to `out`.
pub fn encrypt(conn: &mut Connection, data: &[u8], out: &mut Vec<u8>) -> Result<()> {
    conn.writer().write_all(data)?;
    flush(conn, out)
}

/// Flushes all pending TLS records into `out`.
pub fn flush(conn: &mut Connection, out: &mut Vec<u8>) -> Result<()> {
    while conn.wants_write() {
        conn.write_tls(out)?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn provider_exposes_tls12_verify_schemes_and_rejects_bad_pem() {
        let verifier = AnyCert(crypto_provider());
        assert!(!verifier.schemes().is_empty());
        assert!(server_from_pem(b"not-a-cert", b"not-a-key").is_err());
        assert!(client_from_pem(b"not-a-cert", b"not-a-key").is_err());
    }
}
