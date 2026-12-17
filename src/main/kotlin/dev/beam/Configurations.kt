package dev.beam
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.*
import org.springframework.beans.factory.annotation.Value
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import java.util.UUID

data class ConfigurationInput(val name:String,val provider:String,val providerKey:String?=null,
 val maxFileSizeBytes:Long?=null,val excludedSources:List<String> = emptyList(),
 val excludedResolutions:List<String> = emptyList(),val maxStreamsPerResolution:Int=3,
 val fastResults:Boolean=false,val targetStreams:Int=3)
@Service
class Configurations(val store:Store,val secrets:Secrets,
 private val providers:org.springframework.beans.factory.ObjectProvider<StreamProviders>,
 private val transport:TransportPolicy,
 private val lanAddon:LanAddonAccess,private val mfaPolicy:MfaPolicy):PlaybackConfigurations{
    private val sources=setOf("CAM","TELESYNC","TELECINE","SCREENER","WORKPRINT","TV","WEB","DISC","UNKNOWN")
    fun owned(id:String,owner:String):Map<String,Any?> = store.jdbc.queryForList("SELECT * FROM configurations WHERE id=? AND owner=?",id,owner)
        .firstOrNull()?:reject(404,"NOT_FOUND")
    override fun playbackConfiguration(id:String,ownerId:String):PlaybackConfiguration {
        val row=owned(id,ownerId)
        return PlaybackConfiguration(id,ownerId,row["provider"].toString(),(row["revision"] as Number).toLong(),
            row["name"].toString(),StreamPreferences((row["max_size"] as? Number)?.toLong(),
                row["excluded"].toString().split(',').filter { it.isNotEmpty() }.toSet(),
                row["excluded_resolutions"].toString().split(',').filter { it.isNotEmpty() }.toSet(),
                (row["per_quality"] as Number).toInt(),(row["fast_results"] as Number).toInt()!=0,
                (row["target_streams"] as Number).toInt()),
            ProviderCredential { secrets.decrypt(row["secret"].toString(),"provider:$id") })
    }
    override fun isCurrent(configuration:PlaybackConfiguration):Boolean = store.jdbc.queryForObject(
        "SELECT COUNT(*) FROM configurations WHERE id=? AND owner=? AND provider=? AND revision=?",Long::class.java,
        configuration.id,configuration.ownerId,configuration.providerId,configuration.revision)==1L
    fun addonConfiguration(key:String,id:String):PlaybackConfiguration {
        if(key.length !in 40..64)reject(401,"INVALID_API_KEY")
        val row=store.jdbc.queryForList("SELECT id FROM accounts WHERE key_hash=? AND role='USER' AND change_password=0",secrets.hash(key))
            .firstOrNull()?:reject(401,"INVALID_API_KEY")
        val account=store.account(row["id"].toString())?:reject(401,"INVALID_API_KEY")
        if(mfaPolicy.required(account) && account.mfaSecret==null)reject(401,"INVALID_API_KEY")
        return playbackConfiguration(id,account.id)
    }
    fun safe(c:Map<String,Any?>):Map<String,Any?> = mapOf("id" to c["id"],"name" to c["name"],"provider" to c["provider"],
        "credentialConfigured" to true,"maxFileSizeBytes" to c["max_size"],
        "excludedSources" to c["excluded"].toString().split(",").filter{it.isNotEmpty()},
        "excludedResolutions" to c["excluded_resolutions"].toString().split(",").filter{it.isNotEmpty()},
        "maxStreamsPerResolution" to c["per_quality"],
        "fastResults" to ((c["fast_results"] as Number).toInt()!=0),"targetStreams" to c["target_streams"],
        "connectionStatus" to c["connection_status"],"checkedAt" to c["checked_at"])
    fun save(owner:String,b:ConfigurationInput,id:String?=null):Map<String,Any?>{
        if(b.name.trim().length !in 1..80 || b.provider !in providers.getObject().ids() ||
            (b.maxFileSizeBytes!=null && (b.maxFileSizeBytes<1 || b.maxFileSizeBytes>1000000000000000L)) ||
            b.excludedSources.any{it !in sources} || b.excludedResolutions.any { it !in setOf("2160p","1080p","720p","480p","UNKNOWN") } ||
            b.maxStreamsPerResolution !in 1..20 || b.targetStreams !in 1..100 ||
            (b.fastResults && (b.provider!="torbox" || b.targetStreams >
                (5-b.excludedResolutions.distinct().size)*b.maxStreamsPerResolution)))reject(400,"INVALID_CONFIGURATION")
        val existing=id?.let{owned(it,owner)}
        val key=b.providerKey
        if(existing!=null && existing["provider"]!=b.provider && key==null)reject(400,"INVALID_PROVIDER_KEY")
        if((existing==null && key==null) || (key!=null && (key.isBlank() || key.length>4096 || key.contains('\n') || key.contains('\r'))))reject(400,"INVALID_PROVIDER_KEY")
        val cfgId=id?:UUID.randomUUID().toString()
        return store.atomic {
        if(existing==null){
            store.jdbc.update("INSERT INTO configurations(id,owner,name,provider,secret,max_size,excluded) VALUES(?,?,?,?,?,?,?)",
                cfgId,owner,b.name.trim(),b.provider,secrets.encrypt(key!!,"provider:"+cfgId),b.maxFileSizeBytes,b.excludedSources.distinct().joinToString(","))
        }else if(key!=null){
            store.jdbc.update("UPDATE configurations SET name=?,provider=?,secret=?,max_size=?,excluded=?,revision=revision+1,connection_status='UNTESTED',checked_at=NULL WHERE id=? AND owner=?",
                b.name.trim(),b.provider,secrets.encrypt(key,"provider:"+cfgId),b.maxFileSizeBytes,b.excludedSources.distinct().joinToString(","),cfgId,owner)
        }else{
            store.jdbc.update("UPDATE configurations SET name=?,max_size=?,excluded=? WHERE id=? AND owner=?",
                b.name.trim(),b.maxFileSizeBytes,b.excludedSources.distinct().joinToString(","),cfgId,owner)
        }
        store.jdbc.update("UPDATE configurations SET excluded_resolutions=?,per_quality=?,fast_results=?,target_streams=?,revision=revision+1 WHERE id=? AND owner=?",
            b.excludedResolutions.distinct().joinToString(","),b.maxStreamsPerResolution,if(b.fastResults)1 else 0,b.targetStreams,cfgId,owner)
        safe(owned(cfgId,owner))
        }
    }
    fun refreshStreams(owner:String,id:String) {
        owned(id,owner)
        store.atomic {
            if(store.jdbc.update("UPDATE configurations SET revision=revision+1 WHERE id=? AND owner=?",id,owner)!=1)reject(404,"NOT_FOUND")
            store.audit(owner,id,"STREAM_LINKS_REFRESH_REQUESTED")
            true
        }
    }
    fun installation(a:Account,id:String):Map<String,String>{
        owned(id,a.id)
        val base=transport.publicUrl
        val url=base+"/addon/"+secrets.decrypt(a.keyCipher!!,"beam-key:"+a.id)+"/"+id+"/manifest.json"
        val links=mutableMapOf("manifestUrl" to url)
        if(!transport.insecureHttp)links["installUrl"]=url.replaceFirst("https://","stremio://")
        lanAddon.baseUrl?.let { links["lanManifestUrl"]=it+url.removePrefix(base) }
        return links
    }
}
@RestController
@RequestMapping("/api/configurations")
class ConfigurationController(val configs:Configurations,val auth:AuthController,val limits:AttemptLimits,
 private val providers:StreamProviders){
    @GetMapping fun list(req:HttpServletRequest):List<Map<String,Any?>>{
        val a=auth.account(req,"USER")
        return configs.store.jdbc.queryForList("SELECT * FROM configurations WHERE owner=? ORDER BY name",a.id).map(configs::safe)
    }
    @PostMapping @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    fun create(@RequestBody b:ConfigurationInput,req:HttpServletRequest)=configs.save(auth.account(req,"USER").id,b)
    @PutMapping("/{id}") fun edit(@PathVariable id:String,@RequestBody b:ConfigurationInput,req:HttpServletRequest)=configs.save(auth.account(req,"USER").id,b,id)
    @DeleteMapping("/{id}") @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun delete(@PathVariable id:String,req:HttpServletRequest){
        val a=auth.account(req,"USER");configs.owned(id,a.id)
        configs.store.jdbc.update("DELETE FROM configurations WHERE id=? AND owner=?",id,a.id)
    }
    @GetMapping("/{id}/installation")
    fun install(@PathVariable id:String,req:HttpServletRequest)=configs.installation(auth.account(req,"USER"),id)
    @PostMapping("/{id}/refresh-streams")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun refreshStreams(@PathVariable id:String,req:HttpServletRequest) {
        val account=auth.account(req,"USER")
        limits.check("refresh-streams:"+account.id,10)
        configs.refreshStreams(account.id,id)
    }
    @PostMapping("/{id}/verify")
    fun verify(@PathVariable id:String,req:HttpServletRequest):ConnectionResult{
        val a=auth.account(req,"USER");limits.check("provider:"+a.id,10)
        val c=configs.playbackConfiguration(id,a.id)
        val provider=providers.find(c.providerId)?:reject(400,"INVALID_CONFIGURATION")
        val result=provider.checkConnection(c.credential)
        if(configs.store.jdbc.update("UPDATE configurations SET connection_status=?,checked_at=? WHERE id=? AND owner=? AND revision=?",
            result.status,System.currentTimeMillis(),id,a.id,c.revision)!=1)reject(409,"CONFIGURATION_CHANGED")
        return result
    }
}

@RestController
@RequestMapping("/api/providers")
class ProviderCatalogController(private val auth:AuthController,private val providers:StreamProviders) {
    @GetMapping fun list(req:HttpServletRequest):List<Map<String,String>> {
        auth.account(req,"USER")
        return providers.descriptions()
    }
}
