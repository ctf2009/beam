package dev.beam

import dev.beam.matching.*

import java.net.URI
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

/** Optional addon-only HTTP ingress. Management security and its HTTPS origin are unchanged. */
@Component
class LanAddonAccess(
    @Value("\${beam.lan-addon.enabled:false}") val enabled:Boolean=false,
    @Value("\${beam.lan-addon.url:}") configuredUrl:String=""
) {
    val baseUrl:String? = if(enabled) {
        val uri=URI(configuredUrl)
        require(uri.scheme=="http" && !uri.host.isNullOrBlank() && uri.userInfo==null &&
            uri.rawQuery==null && uri.rawFragment==null && uri.path in setOf("","/") &&
            (uri.port==-1 || uri.port in 1..65535)) { "LAN addon URL must be an HTTP origin" }
        configuredUrl.trimEnd('/')
    } else null

    fun permits(method:String,path:String):Boolean = enabled && method in setOf("GET","HEAD","OPTIONS") &&
        path.matches(Regex("/addon/[A-Za-z0-9_-]{40,64}/[a-fA-F0-9-]{36}/(manifest\\.json|stream/(movie|series)/tt[0-9]{7,10}(:[0-9]{1,6}:[0-9]{1,6})?\\.json)"))
}
