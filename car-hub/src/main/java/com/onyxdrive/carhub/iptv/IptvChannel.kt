package com.onyxdrive.carhub.iptv

data class IptvChannel(
    val id: String,
    val name: String,
    val url: String,
    val group: String = DEFAULT_GROUP,
    val logoUrl: String? = null
) {
    companion object {
        const val DEFAULT_GROUP = "TV Aberta"
    }
}
