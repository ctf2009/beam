package dev.beam

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.boot.WebApplicationType
import java.nio.file.Files
import java.nio.file.Path
import org.springframework.aot.AotDetector
import org.springframework.context.ConfigurableApplicationContext

@SpringBootApplication
@org.springframework.scheduling.annotation.EnableScheduling
class BeamApplication

/** AOT fixes the servlet bean graph at build time. Keep that context for operator
 * commands, but disable every connector so bootstrap/recovery never serves HTTP.
 */
private fun operatorApplication(): ConfigurableApplicationContext =
    if (AotDetector.useGeneratedArtifacts()) {
        runApplication<BeamApplication>("--server.port=-1", "--server.ssl.enabled=false") {
            setWebApplicationType(WebApplicationType.SERVLET)
        }
    } else {
        runApplication<BeamApplication> {
            setWebApplicationType(WebApplicationType.NONE)
            setDefaultProperties(mapOf("server.ssl.enabled" to "false"))
        }
    }

fun main(args: Array<String>) {
    Files.createDirectories(Path.of(System.getenv("BEAM_DATA_DIR") ?: "./data"))
    if(args.firstOrNull()=="prowlarr" && args.getOrNull(1)=="configure") {
        // Local operator provisioning: key travels over stdin, never command arguments.
        val key=System.`in`.bufferedReader().readLine() ?: error("API key required on stdin")
        val url=args.getOrNull(2) ?: error("Prowlarr base URL required")
        operatorApplication().use { context ->
            context.getBean(ProwlarrConfiguration::class.java).save(ProwlarrInput(url,key,true),"SERVER")
            println("Prowlarr connection saved and enabled in GENERIC mode.")
        }
    }else if(args.firstOrNull()=="admin"){
        val context=operatorApplication()
        context.use {
            val accounts=context.getBean(Accounts::class.java)
            val console=System.console() ?: error("Run this command in an interactive terminal.")
            when(args.getOrNull(1)){
                "bootstrap" -> {
                    val name=console.readLine("Admin username: ")
                    val password=console.readPassword("Password (15–128 characters): ")
                    val confirm=console.readPassword("Repeat password: ")
                    try{
                        require(password.contentEquals(confirm)){"Passwords differ"}
                        accounts.create(name,"ADMIN",String(password),false,"SERVER")
                        println("Admin created. Sign in; MFA enrolment follows the admin security policy.")
                    }finally{password.fill(' ');confirm.fill(' ')}
                }
                "reset-mfa" -> {
                    require(console.readLine("Clear admin MFA and revoke sessions? Type RESET: ")=="RESET")
                    val id=accounts.store.jdbc.queryForObject("SELECT id FROM accounts WHERE role='ADMIN'",String::class.java)!!
                    accounts.resetMfa(accounts.store.account(id)!!,"SERVER")
                    println("Admin MFA reset. Sign in with the existing password; enrolment is required when admin MFA is enabled.")
                }
                else -> error("Usage: admin bootstrap | admin reset-mfa")
            }
        }
    }else runApplication<BeamApplication>(*args)
}
