package dev.beam

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.nio.file.Files

class ProviderSchemaTests {
    @Test fun legacyConfigurationsMigrateWithoutChangingSecretsRevisionsOrPreferences() {
        HikariDataSource(HikariConfig().apply {
            jdbcUrl="jdbc:sqlite:"+Files.createTempDirectory("beam-provider-schema-").resolve("beam.db")
            maximumPoolSize=1;connectionInitSql="PRAGMA foreign_keys=ON"
        }).use { ds ->
            val jdbc=JdbcTemplate(ds);val tx=TransactionTemplate(DataSourceTransactionManager(ds))
            Store(jdbc,tx)
            jdbc.update("INSERT INTO accounts(id,username,role,password_hash) VALUES('owner','fixture','USER','not-a-real-password-hash')")
            jdbc.execute("DROP TABLE configurations")
            jdbc.execute("""CREATE TABLE configurations(id TEXT PRIMARY KEY,owner TEXT NOT NULL REFERENCES accounts(id),
                name TEXT NOT NULL,provider TEXT NOT NULL CHECK(provider='premiumize'),secret TEXT NOT NULL,
                revision INTEGER NOT NULL DEFAULT 1,max_size INTEGER,excluded TEXT NOT NULL,
                connection_status TEXT NOT NULL DEFAULT 'UNTESTED',checked_at INTEGER,
                excluded_resolutions TEXT NOT NULL DEFAULT '',per_quality INTEGER NOT NULL DEFAULT 3)""")
            jdbc.update("INSERT INTO configurations VALUES('config','owner','Living room','premiumize','encrypted-fixture',7,9000,'CAM','CONNECTED',1234,'2160p',2)")
            val before=jdbc.queryForList("SELECT * FROM configurations")
            Store(jdbc,tx)
            val migrated=jdbc.queryForList("SELECT * FROM configurations")
            assertEquals(before,migrated.map { row -> row.filterKeys { it !in setOf("fast_results","target_streams") } })
            assertEquals(0,(migrated.single()["fast_results"] as Number).toInt())
            assertEquals(3,(migrated.single()["target_streams"] as Number).toInt())
            Store(jdbc,tx) // Migration is idempotent.
            assertEquals(migrated,jdbc.queryForList("SELECT * FROM configurations"))
            jdbc.update("UPDATE configurations SET provider='fixture-provider' WHERE id='config'")
            assertThrows(Exception::class.java) { jdbc.update("UPDATE configurations SET owner='missing' WHERE id='config'") }
            assertTrue(jdbc.queryForList("PRAGMA foreign_key_check").isEmpty())
        }
    }
}
