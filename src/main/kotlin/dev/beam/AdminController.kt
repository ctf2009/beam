package dev.beam

import dev.beam.matching.*
import org.springframework.web.bind.annotation.*
import jakarta.servlet.http.HttpServletRequest

data class CreateUser(val username:String)
@RestController
@RequestMapping("/api/admin/users")
class AdminController(val auth:AuthController,val accounts:Accounts){
    @GetMapping fun list(req:HttpServletRequest):List<Map<String,Any?>>{
        auth.account(req,"ADMIN")
        return accounts.store.jdbc.queryForList("SELECT id,username,role,change_password,mfa_secret IS NOT NULL AS mfa_enabled FROM accounts WHERE role='USER'")
    }
    @PostMapping
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    fun create(@RequestBody b:CreateUser,req:HttpServletRequest):Map<String,Any>{
        val admin=auth.account(req,"ADMIN",true);val temp=accounts.secrets.randomToken()
        val a=accounts.create(b.username,"USER",temp,true,admin.id)
        return mapOf("id" to a.id,"username" to a.username,"role" to "USER","temporaryPassword" to temp,"beamApiKeyCreated" to true)
    }
    private fun target(id:String):Account{
        val a=accounts.store.account(id)?:reject(404,"NOT_FOUND")
        if(a.role!="USER")reject(403,"ACCESS_DENIED")
        return a
    }
    @PostMapping("/{id}/temporary-password")
    fun temp(@PathVariable id:String,req:HttpServletRequest):Map<String,Any>{
        val admin=auth.account(req,"ADMIN",true)
        return accounts.temporaryPassword(target(id),admin.id)
    }
    @PostMapping("/{id}/mfa-reset")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun reset(@PathVariable id:String,req:HttpServletRequest){
        val admin=auth.account(req,"ADMIN",true);accounts.resetMfa(target(id),admin.id)
    }
}
