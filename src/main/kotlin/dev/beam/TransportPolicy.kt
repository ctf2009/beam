package dev.beam

import java.net.URI
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.boot.web.server.WebServerFactoryCustomizer
import org.springframework.boot.web.server.servlet.ConfigurableServletWebServerFactory
import org.springframework.boot.web.server.autoconfigure.ServerProperties
import org.springframework.boot.web.server.Cookie
import org.springframework.boot.web.server.Ssl
import org.springframework.core.Ordered

/** Explicit transport opt-in. It never changes authentication, authorization or CSRF rules. */
@Component
class TransportPolicy(
    @Value("\${beam.allow-insecure-http:false}") val insecureHttp:Boolean=false,
    @Value("\${beam.public-url}") configuredUrl:String,
    @Value("\${beam.additional-ui-origins:}") configuredOrigins:String=""
) {
    val publicUrl=configuredUrl.trimEnd('/')
    val cookieName=if(insecureHttp) "BEAM_SESSION_HTTP" else "__Host-BEAM_SESSION"
    val additionalOrigins=configuredOrigins.split(',').map{it.trim().trimEnd('/')}.filter{it.isNotEmpty()}.toSet()
    init {
        val uri=URI(publicUrl)
        require(!uri.host.isNullOrBlank() && uri.userInfo==null && uri.rawQuery==null &&
            uri.rawFragment==null && uri.path.isEmpty() && (uri.port==-1 || uri.port in 1..65535)) {
            "BEAM_PUBLIC_URL must be an origin without credentials, path, query or fragment"
        }
        require(uri.scheme==if(insecureHttp) "http" else "https") {
            "BEAM_PUBLIC_URL must use HTTPS unless BEAM_ALLOW_INSECURE_HTTP=true; HTTP-only mode requires an HTTP URL"
        }
        additionalOrigins.forEach { origin ->
            val extra=URI(origin)
            require(extra.scheme=="https" && !extra.host.isNullOrBlank() && extra.userInfo==null &&
                extra.rawQuery==null && extra.rawFragment==null && extra.path.isEmpty() &&
                (extra.port==-1 || extra.port in 1..65535)) { "Additional UI origins must be explicit HTTPS origins" }
        }
    }
    fun acceptsOrigin(origin:String)=origin==publicUrl || origin in additionalOrigins
    fun expiredCookie()="$cookieName=; Path=/;"+(if(insecureHttp) "" else " Secure;")+" HttpOnly; SameSite=Lax; Max-Age=0"
}

@Component
@ConditionalOnWebApplication
class TransportWebServerPolicy(private val policy:TransportPolicy,private val properties:ServerProperties):
    WebServerFactoryCustomizer<ConfigurableServletWebServerFactory>,Ordered {
    override fun getOrder()=100 // Apply after Boot's standard server-property customizer.
    override fun customize(factory:ConfigurableServletWebServerFactory) {
        val session=properties.servlet.session
        session.cookie.name=policy.cookieName
        session.cookie.secure=!policy.insecureHttp
        session.cookie.httpOnly=true
        session.cookie.path="/"
        session.cookie.domain=null
        session.cookie.sameSite=Cookie.SameSite.LAX
        factory.setSession(session)
        if(policy.insecureHttp) factory.setSsl(Ssl().apply { isEnabled=false })
    }
}
