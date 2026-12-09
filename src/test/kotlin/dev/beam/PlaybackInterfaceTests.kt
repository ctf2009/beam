package dev.beam

import dev.beam.matching.*

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

/** Exercise the exact Beam-facing interface, without Premiumize endpoints or SQLite. */
class PlaybackInterfaceTests {
    private val video=VideoRequest.parse("movie","tt0133093")!!
    private fun configuration(provider:String="alternative",revision:Long=1)=PlaybackConfiguration(
        "config","owner",provider,revision,"Living room",StreamPreferences(null,emptySet(),emptySet(),3),
        ProviderCredential { error("Application caller must not read provider credentials") })
    private class Configs(var current:PlaybackConfiguration):PlaybackConfigurations {
        override fun playbackConfiguration(id:String,ownerId:String)=current
        override fun isCurrent(configuration:PlaybackConfiguration)=current.revision==configuration.revision &&
            current.id==configuration.id && current.ownerId==configuration.ownerId && current.providerId==configuration.providerId
    }
    @Test fun applicationIsIndependentOfProviderStepsAndChecksConfigurationBeforeAndAfter() {
        val config=configuration();val configs=Configs(config)
        var calls=0
        val provider=object:StreamProvider {
            override val id="alternative"
            override fun checkConnection(credential:ProviderCredential)=ConnectionResult("CONNECTED")
            override fun resolve(request:PlaybackRequest):StreamResult {
                assertSame(config,request.configuration);assertEquals(video,request.video);calls++
                // Simulates a completely different implementation: no cache/check or directdl concept.
                return StreamResult(StreamStatus.FOUND,listOf(PlayableStream("Example","Movie","https://example.invalid/file",emptyMap())),true)
            }
        }
        val playback=PlaybackService(StreamProviders(listOf(provider)),configs,true,true)
        assertEquals(StreamStatus.FOUND,playback.streams(video,config).status);assertEquals(1,calls)
        configs.current=configuration(revision=2)
        assertEquals(StreamStatus.CONFIGURATION_CHANGED,playback.streams(video,config).status);assertEquals(1,calls)
        configs.current=config
        val changing=object:StreamProvider by provider {
            override fun resolve(request:PlaybackRequest):StreamResult {
                configs.current=configuration(revision=3)
                return provider.resolve(request)
            }
        }
        val result=PlaybackService(StreamProviders(listOf(changing)),configs,true,true).streams(video,config)
        assertEquals(StreamStatus.CONFIGURATION_CHANGED,result.status);assertTrue(result.streams.isEmpty())
    }
    @Test fun missingDisabledAndDuplicateProvidersAreExplicit() {
        val config=configuration();val configs=Configs(config)
        assertEquals(StreamStatus.NOT_CONFIGURED,PlaybackService(StreamProviders(emptyList()),configs,true,true).streams(video,config).status)
        assertEquals(StreamStatus.DISABLED,PlaybackService(StreamProviders(emptyList()),configs,false,true).streams(video,config).status)
        val provider=object:StreamProvider {
            override val id="alternative"
            override fun checkConnection(credential:ProviderCredential)=ConnectionResult("CONNECTED")
            override fun resolve(request:PlaybackRequest)=StreamResult(StreamStatus.UNAVAILABLE)
        }
        assertThrows(IllegalArgumentException::class.java) { StreamProviders(listOf(provider,provider)) }
        assertEquals(StreamStatus.UNAVAILABLE,PlaybackService(StreamProviders(listOf(provider)),configs,true,true).streams(video,config).status)
        assertFalse(config.credential.toString().contains("secret"))
    }
}
