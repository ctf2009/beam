package dev.beam
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter

data class LoginState(val id:String,var epoch:Long,var stage:String,var verifiedMfa:Boolean=false,
 val started:Long=System.currentTimeMillis(),var authenticatedAt:Long=0,var pendingSecret:String?=null,
 var pendingId:String?=null,var pendingAt:Long=0,var attempts:Int=0)

@Configuration
@ConditionalOnWebApplication
class SecurityConfig {
    @Bean
    fun noDefaultUsers():org.springframework.security.core.userdetails.UserDetailsService =
        org.springframework.security.core.userdetails.UserDetailsService { throw org.springframework.security.core.userdetails.UsernameNotFoundException("Not available") }
    @Bean
    fun chain(http:HttpSecurity,store:Store,lanAddon:LanAddonAccess,transport:TransportPolicy):SecurityFilterChain {
        http.csrf{it.csrfTokenRepository(HttpSessionCsrfTokenRepository())
            .csrfTokenRequestHandler(XorCsrfTokenRequestAttributeHandler()).ignoringRequestMatchers("/addon/**")}
        http.authorizeHttpRequests{it
            .requestMatchers("/","/index.html","/assets/**","/favicon.ico","/api/auth/**","/addon/**","/error").permitAll()
            .requestMatchers("/api/admin/**").hasRole("ADMIN")
            .requestMatchers("/actuator/metrics","/actuator/metrics/**").hasRole("ADMIN")
            .requestMatchers("/api/**").authenticated().anyRequest().denyAll()}
        http.formLogin{it.disable()}.httpBasic{it.disable()}.logout{it.disable()}
        http.requestCache{it.disable()}
        http.headers{h->
            if(transport.insecureHttp)h.httpStrictTransportSecurity{it.disable()}
            h.contentSecurityPolicy{it.policyDirectives("default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")}
            h.referrerPolicy{it.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER)}
        }
        http.exceptionHandling{it.authenticationEntryPoint{_,r,_->problem(r,401,"AUTHENTICATION_REQUIRED")}
            .accessDeniedHandler{_,r,_->problem(r,403,"ACCESS_DENIED_OR_CSRF")}}
        http.addFilterBefore(object:OncePerRequestFilter(){
            override fun doFilterInternal(req:HttpServletRequest,res:HttpServletResponse,chain:FilterChain){
                res.setHeader("Cache-Control","no-store")
                if(req.getHeader("X-Beam-Lan-Addon")=="true" && !lanAddon.permits(req.method,req.requestURI)) {
                    problem(res,404,"NOT_FOUND");return
                }
                if(req.requestURI.startsWith("/api/") && req.method !in setOf("GET","HEAD","OPTIONS")){
                    val expected=transport.publicUrl
                    val origin=req.getHeader("Origin") ?: req.getHeader("Referer")?.let{
                        try{java.net.URI(it).let{u->u.scheme+"://"+u.rawAuthority}}catch(_:Exception){"invalid"}
                    }
                    if(origin!=null && origin!=expected){problem(res,403,"ORIGIN_DENIED");return}
                }
                val session=req.getSession(false);val state=session?.getAttribute("login") as? LoginState
                if(state!=null){
                    val a=store.account(state.id)
                    val life=if(state.stage=="AUTHENTICATED")43200000L else 600000L
                    if(a==null || a.epoch!=state.epoch || System.currentTimeMillis()-state.started>life)session.invalidate()
                    else if(state.stage=="AUTHENTICATED" && !a.changePassword && a.mfaSecret!=null){
                        SecurityContextHolder.getContext().authentication=UsernamePasswordAuthenticationToken(a.id,null,listOf(SimpleGrantedAuthority("ROLE_"+a.role)))
                    }
                }
                chain.doFilter(req,res)
            }
        },AnonymousAuthenticationFilter::class.java)
        return http.build()
    }
}
fun problem(res:HttpServletResponse,status:Int,code:String){
    res.status=status;res.contentType="application/problem+json"
    res.writer.write("""{"status":${status},"code":"${code}"}""")
}
