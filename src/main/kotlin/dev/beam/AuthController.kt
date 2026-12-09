package dev.beam
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.bind.annotation.*
import org.springframework.security.web.csrf.CsrfToken
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository
import org.springframework.stereotype.Component
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Component
class AttemptLimits{
    private data class Bucket(var count:Int,val until:Long)
    private val values=ConcurrentHashMap<String,Bucket>()
    @Synchronized fun check(key:String,limit:Int){
        val now=System.currentTimeMillis()
        values.entries.removeIf{it.value.until<now}
        if(values.size>10000)reject(429,"TOO_MANY_ATTEMPTS")
        val b=values.computeIfAbsent(key){Bucket(0,now+300000)}
        if(++b.count>limit)reject(429,"TOO_MANY_ATTEMPTS")
    }
}
data class LoginRequest(val username:String,val password:String)
data class CodeRequest(val code:String)
data class PasswordRequest(val newPassword:String)
data class ConfirmRequest(val enrolmentId:String,val code:String)
data class ReauthRequest(val password:String,val code:String="")

@RestController
class AuthController(val accounts:Accounts,val limits:AttemptLimits,private val transport:TransportPolicy,private val mfaPolicy:MfaPolicy){
    private val store get()=accounts.store
    fun state(req:HttpServletRequest):LoginState=(req.getSession(false)?.getAttribute("login") as? LoginState)?:reject(401,"AUTHENTICATION_REQUIRED")
    fun account(req:HttpServletRequest,role:String?=null,recent:Boolean=false):Account {
        val s=state(req);val a=store.account(s.id)?:reject(401,"SESSION_EXPIRED")
        if(s.stage!="AUTHENTICATED" || a.epoch!=s.epoch || a.changePassword || !mfaPolicy.permitsSession(a,s))reject(403,"ACCESS_DENIED")
        if(role!=null && a.role!=role)reject(403,"ACCESS_DENIED")
        if(recent && System.currentTimeMillis()-s.authenticatedAt>300000)reject(403,"REAUTHENTICATION_REQUIRED")
        return a
    }
    private fun step(req:HttpServletRequest,stage:String):Pair<LoginState,Account>{
        val s=state(req);val a=store.account(s.id)?:reject(401,"SESSION_EXPIRED")
        if(a.epoch!=s.epoch)reject(401,"SESSION_EXPIRED")
        if(s.stage!=stage)reject(403,"STEP_NOT_ALLOWED")
        return s to a
    }
    private fun renew(req:HttpServletRequest,res:HttpServletResponse){
        req.changeSessionId();HttpSessionCsrfTokenRepository().saveToken(null,req,res)
    }
    private fun advance(s:LoginState,a:Account,req:HttpServletRequest,res:HttpServletResponse):Map<String,Any>{
        s.epoch=a.epoch
        s.stage=when{
            mfaPolicy.required(a) && a.mfaSecret!=null && !s.verifiedMfa->"VERIFY_MFA"
            a.changePassword->"CHANGE_PASSWORD"
            mfaPolicy.required(a) && a.mfaSecret==null->"ENROL_MFA"
            else->"AUTHENTICATED"
        }
        if(s.stage=="AUTHENTICATED"){s.authenticatedAt=System.currentTimeMillis();renew(req,res)}
        return status(req)
    }
    private fun status(req:HttpServletRequest):Map<String,Any>{
        val s=req.getSession(false)?.getAttribute("login") as? LoginState
        if(s==null)return mapOf("authenticated" to false,"stage" to "ANONYMOUS")
        val a=store.account(s.id)?:reject(401,"SESSION_EXPIRED")
        return if(s.stage=="AUTHENTICATED")mapOf("authenticated" to true,"stage" to s.stage,"account" to mapOf("id" to a.id,"username" to a.username,"role" to a.role,"mfaRequired" to mfaPolicy.required(a)))
        else mapOf("authenticated" to false,"stage" to s.stage,"challengeExpiresInSeconds" to ((s.started+600000-System.currentTimeMillis())/1000).coerceAtLeast(0))
    }
    @GetMapping("/api/auth/session")
    fun session(req:HttpServletRequest):Map<String,Any>{
        val token=req.getAttribute(CsrfToken::class.java.name) as CsrfToken
        return status(req)+mapOf("csrf" to mapOf("headerName" to token.headerName,"token" to token.token),
            "security" to mapOf("insecureHttp" to transport.insecureHttp))
    }
    @GetMapping("/api/auth/csrf")
    fun csrf(req:HttpServletRequest):Map<String,String>{
        val t=req.getAttribute(CsrfToken::class.java.name) as CsrfToken
        return mapOf("headerName" to t.headerName,"token" to t.token)
    }
    @PostMapping("/api/auth/login")
    fun login(@RequestBody b:LoginRequest,req:HttpServletRequest,res:HttpServletResponse):Map<String,Any>{
        limits.check("ip:"+req.remoteAddr,20);limits.check("login:"+b.username.lowercase().take(128),5)
        val a=accounts.passwordLogin(b.username,b.password)
        req.getSession().setAttribute("login",LoginState(a.id,a.epoch,"ANONYMOUS"))
        renew(req,res)
        return advance(state(req),a,req,res)
    }
    @PostMapping("/api/auth/required-password-change")
    fun requiredPassword(@RequestBody b:PasswordRequest,req:HttpServletRequest,res:HttpServletResponse):Map<String,Any>{
        val(s,a)=step(req,"CHANGE_PASSWORD")
        accounts.changePassword(a,b.newPassword)
        return advance(s,store.account(a.id)!!,req,res)
    }
    @PostMapping("/api/auth/mfa/enrolment")
    fun enrol(req:HttpServletRequest):Map<String,Any>{
        val(s,a)=step(req,"ENROL_MFA")
        limits.check("enrol:"+a.id,5)
        val secret=accounts.secrets.newTotpSecret()
        s.pendingSecret=accounts.secrets.encrypt(secret,"mfa:"+a.id);s.pendingId=UUID.randomUUID().toString();s.pendingAt=System.currentTimeMillis()
        return mapOf("enrolmentId" to s.pendingId!!,"secret" to secret,"issuer" to "beam","accountName" to a.username,
            "otpauthUri" to "otpauth://totp/beam:"+a.username+"?secret="+secret+"&issuer=beam&algorithm=SHA1&digits=6&period=30",
            "expiresInSeconds" to 600)
    }
    @PostMapping("/api/auth/mfa/enrolment/confirm")
    fun confirm(@RequestBody b:ConfirmRequest,req:HttpServletRequest,res:HttpServletResponse):Map<String,Any>{
        val(s,a)=step(req,"ENROL_MFA")
        limits.check("mfa:"+a.id,5)
        if(++s.attempts>5 || s.pendingId!=b.enrolmentId || s.pendingSecret==null || System.currentTimeMillis()-s.pendingAt>600000)
            reject(409,"ENROLMENT_EXPIRED")
        val accepted=accounts.secrets.matchingStep(accounts.secrets.decrypt(s.pendingSecret!!,"mfa:"+a.id),b.code)?:reject(401,"MFA_CODE_INVALID")
        if(store.jdbc.update("UPDATE accounts SET mfa_secret=?,last_totp=?,epoch=epoch+1 WHERE id=? AND epoch=? AND mfa_secret IS NULL",
            s.pendingSecret,accepted,a.id,a.epoch)!=1)reject(409,"ENROLMENT_REPLACED")
        s.pendingSecret=null;s.pendingId=null;s.verifiedMfa=true
        store.audit(a.id,a.id,"MFA_ENROLLED")
        return advance(s,store.account(a.id)!!,req,res)
    }
    @PostMapping("/api/auth/mfa/verify")
    fun verify(@RequestBody b:CodeRequest,req:HttpServletRequest,res:HttpServletResponse):Map<String,Any>{
        val(s,a)=step(req,"VERIFY_MFA")
        limits.check("mfa:"+a.id,5)
        if(++s.attempts>5){req.session.invalidate();reject(401,"SESSION_EXPIRED")}
        accounts.verifyTotp(a,b.code);s.verifiedMfa=true
        return advance(s,store.account(a.id)!!,req,res)
    }
    @PostMapping("/api/auth/reauthenticate")
    fun reauth(@RequestBody b:ReauthRequest,req:HttpServletRequest,res:HttpServletResponse):Map<String,Any>{
        val a=account(req)
        limits.check("reauth:"+a.id,5)
        accounts.passwordLogin(a.username,b.password)
        if(mfaPolicy.required(a)){accounts.verifyTotp(a,b.code);state(req).verifiedMfa=true}
        state(req).authenticatedAt=System.currentTimeMillis();renew(req,res)
        return status(req)
    }
    @PostMapping("/api/account/password")
    fun password(@RequestBody b:PasswordRequest,req:HttpServletRequest,res:HttpServletResponse):Map<String,Any>{
        val a=account(req,recent=true);accounts.changePassword(a,b.newPassword)
        return advance(state(req),store.account(a.id)!!,req,res)
    }
    @PostMapping("/api/account/api-key/rotate")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun rotate(req:HttpServletRequest){accounts.rotate(account(req,"USER",true))}
    @PostMapping("/api/auth/logout")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun logout(req:HttpServletRequest,res:HttpServletResponse){
        req.getSession(false)?.invalidate()
        res.addHeader("Set-Cookie",transport.expiredCookie())
    }
}
@RestControllerAdvice
class Errors{
    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException::class)
    fun missing(res:HttpServletResponse)=problem(res,404,"NOT_FOUND")
    @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException::class)
    fun method(res:HttpServletResponse)=problem(res,405,"METHOD_NOT_ALLOWED")
    @ExceptionHandler(Exception::class)
    fun unavailable(e:Exception,res:HttpServletResponse){
        org.slf4j.LoggerFactory.getLogger(Errors::class.java).warn("Request failed safely: {}",e.javaClass.simpleName)
        problem(res,503,"SERVICE_UNAVAILABLE")
    }
    @ExceptionHandler(ApiError::class)
    fun api(e:ApiError,res:HttpServletResponse){
        if(e.status==429)res.setHeader("Retry-After","300")
        problem(res,e.status,e.code)
    }
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException::class)
    fun bad(res:HttpServletResponse)=problem(res,400,"INVALID_REQUEST")
}
