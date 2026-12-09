package dev.beam

import dev.beam.matching.*

import java.net.URI
import java.net.URLDecoder

object TorrentIdentity {
    fun hash(explicit:String,magnet:String):String? {
        val direct=explicit.takeIf { it.matches(Regex("[a-fA-F0-9]{40}")) }?.lowercase()
        val magnetHashes=runCatching {
            if(magnet.length>16384 || !magnet.startsWith("magnet:?"))return@runCatching emptyList<String>()
            URI(magnet) // reject malformed URI
            magnet.substringAfter('?').split('&').filter { it.startsWith("xt=") }.mapNotNull {
                URLDecoder.decode(it.substringAfter('='),Charsets.UTF_8).removePrefix("urn:btih:")
                    .takeIf { value -> value.matches(Regex("[a-fA-F0-9]{40}")) }?.lowercase()
            }.distinct()
        }.getOrDefault(emptyList())
        if(magnetHashes.size>1 || direct!=null && magnetHashes.any { it!=direct })return null
        return direct?:magnetHashes.singleOrNull()
    }
}
