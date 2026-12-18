package dev.beam

import dev.beam.matching.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AnimeMappingTests {
    private val title=TitleMetadata("tt0388629","series","One Piece",1999,null,"cinemeta","tt0388629")
    private val ep=EpisodeMetadata("tt0388629:19:8","tt0388629",19,8,"Pudding","2017-05-07T14:15:00Z",6039176)
    private val content=MediaContent(title,ep,listOf(ep))
    private val source=AnimeMappingSnapshot(title.imdbId,"https://api.ani.zip/mappings?imdb_id=${title.imdbId}",1,
        listOf(AnimeEpisodeFact(6039176,787,"2017-05-07")))
    private val validator=AnimeFileValidation(BasicMovieValidator())
    private val mapped=content.copy(animeMappings=AnimeMappingResolver.verify(content,source))
    private fun candidate(name:String)=ReleaseCandidate("test",1,name,null,"a".repeat(40))
    @Test fun actualResolverAndTelemetryAcceptMappingCacheHitAndMiss() {
        val registry=io.micrometer.core.instrument.simple.SimpleMeterRegistry()
        val telemetry=BeamTelemetry(registry)
        val cache=org.mockito.Mockito.mock(ContentCache::class.java)
        val adapter=object:AnimeMappingAdapter { override fun fetch(imdbId:String)=source }
        try {
            val resolver=AnimeMappingResolver(adapter,cache,telemetry,true)
            assertEquals(787,resolver.enrich(content).animeMappings.single().absoluteNumber)
            org.mockito.Mockito.`when`(cache.get(org.mockito.Mockito.anyString(),
                org.mockito.Mockito.eq(AnimeMappingSnapshot::class.java)?:AnimeMappingSnapshot::class.java,
                org.mockito.Mockito.anyString(),org.mockito.Mockito.eq(false),org.mockito.Mockito.anyLong()))
                .thenReturn(source)
            assertEquals(787,resolver.enrich(content).animeMappings.single().absoluteNumber)
            assertEquals(1.0,registry.get("beam.cache.requests").tag("cache","anime-mapping").tag("result","HIT").counter().count())
            assertEquals(1.0,registry.get("beam.cache.requests").tag("cache","anime-mapping").tag("result","MISS").counter().count())
            assertTrue(telemetry.recent.snapshot().all { it.attributes["beam.outcome"]=="VERIFIED" })
        } finally { telemetry.close();registry.close() }
    }
    @Test fun mappingRequiresBothSeriesAndStableEpisodeIdentityAndAirDate() {
        assertEquals(787,mapped.animeMappings.single().absoluteNumber)
        assertTrue(AnimeMappingResolver.verify(content,source.copy(imdbId="tt11737520")).isEmpty())
        assertTrue(AnimeMappingResolver.verify(content.copy(episode=ep.copy(tvdbId=null),seasonEpisodes=emptyList()),source).isEmpty())
        assertTrue(AnimeMappingResolver.verify(content,source.copy(episodes=listOf(AnimeEpisodeFact(123,787,"2017-05-07")))).isEmpty())
        assertTrue(AnimeMappingResolver.verify(content,source.copy(episodes=listOf(AnimeEpisodeFact(6039176,787,"2017-05-08")))).isEmpty())
    }
    @Test fun duplicateMappingsFailClosed() {
        assertTrue(AnimeMappingResolver.verify(content,source.copy(episodes=source.episodes+source.episodes)).isEmpty())
        assertTrue(AnimeMappingResolver.verify(content,source.copy(episodes=source.episodes+AnimeEpisodeFact(99,787,"2017-05-07"))).isEmpty())
    }
    @Test fun dimensionsEnforceResolutionExclusionsAndRejectConflictingLabels() {
        val name="[Group] One Piece 787 [1280x720].mkv"
        val matches=validator.select(mapped,candidate(name),listOf(ProviderFile(name,1234,"https://example.invalid/video")))
        assertEquals("720p",matches.single().media.facts.resolution)
        val presentation=StreamPresentation(org.mockito.Mockito.mock(BeamTelemetry::class.java))
        assertTrue(presentation.select("series",StreamPreferences(null,emptySet(),setOf("720p"),10),
            matches.map { it.media to it.file },observe=false).isEmpty())
        assertTrue(validator.select(mapped,candidate("One Piece 787 1080p"),
            listOf(ProviderFile(name,1234,"https://example.invalid/video"))).isEmpty())
        val technical=BasicMovieValidator()
        assertNull(technical.technicalFacts("1080p 1280x720"))
        assertEquals("1080p",technical.technicalFacts("[1920x1080]")!!.resolution)
        assertEquals("2160p",technical.technicalFacts("[3840x2160]")!!.resolution)
        assertEquals("480p",technical.technicalFacts("[848x480]")!!.resolution)
    }
    @Test fun parserAcceptsObservedAnimeNamesAndRejectsChecksumMatches() {
        for(name in listOf("[Hatsuyuki]_One_Piece_787_[8bit][1280x720] [F217C6C5].mp4",
            "[Hatsuyuki]_One_Piece_787_[10bit][1280x720][86D04787].mkv", "[Group] One Piece - 787 [1080p].mkv")) {
            assertTrue(validator.accepts(mapped,candidate(name)),name)
            val files=listOf(ProviderFile(name,1234,"https://example.invalid/video"))
            assertEquals(1,validator.select(mapped,candidate(name),files).size,name)
        }
        for(name in listOf("[Erai-raws] One Piece - 1014 [1080p][Multiple Subtitle][07877D5E].mkv",
            "[Tsuki] One Piece 660 [848x480][D67E787E].avi", "One Piece [787] 1080p",
            "One Piece 787 1080p 788", "One Piece 787 1080p EP788", "Other Show 787 1080p", "One Piece 787 & 788 1080p", "One Piece S19E08 787 1080p"))
            assertFalse(validator.accepts(mapped,candidate(name)),name)
        assertFalse(validator.accepts(content,candidate("One Piece 787 1080p")))
    }
    @Test fun packMapsOnlyVerifiedSiblingsAndRejectsDuplicateMainFilesAndCombinedFiles() {
        val sibling=ep.copy(videoId="tt0388629:19:9",episode=9,tvdbId=6039177,releasedAt="2017-05-14T14:15:00Z")
        val base=content.copy(seasonEpisodes=listOf(ep,sibling))
        val snapshot=source.copy(episodes=source.episodes+AnimeEpisodeFact(6039177,788,"2017-05-14"))
        val pack=base.copy(animeMappings=AnimeMappingResolver.verify(base,snapshot))
        val torrent=candidate("[Group] One Piece 787-788 1080p")
        val files=listOf(ProviderFile("One Piece 787 1080p.mkv",12,"https://example.invalid/1"),
            ProviderFile("One Piece 788 1080p.mkv",12,"https://example.invalid/2"),
            ProviderFile("One Piece 787-788 1080p.mkv",12,"https://example.invalid/3"))
        val matches=validator.select(pack,torrent,files)
        assertEquals(listOf(ep.videoId,sibling.videoId),matches.map { it.content.episode!!.videoId })
        assertTrue(matches.all { it.packDerived })
        assertFalse(validator.accepts(mapped,torrent))
        assertEquals(1,validator.select(pack,torrent,files+ProviderFile("One Piece 787 1080p.mp4",12,"https://example.invalid/4")).size)
    }
    @Test fun conflictsInPathsAndReleaseIdentityAreRejected() {
        val torrent=candidate("One Piece 787 1080p")
        for(path in listOf("../One Piece 787 1080p.mkv","One Piece S01E01/One Piece 787 1080p.mkv","sample/One Piece 787 1080p.mkv","One Piece 788 1080p/One Piece 787 1080p.mkv"))
            assertTrue(validator.select(mapped,torrent,listOf(ProviderFile(path,12,"https://example.invalid/1"))).isEmpty(),path)
        val single=SingleEpisodeValidation(BasicFilenameParser(),StrictEpisodeValidator(),BasicMovieValidator())
        val matcher=SingleEpisodeContentMatcher(single,SeasonPackValidation(single,BasicFilenameParser(),StrictEpisodeValidator(),BasicMovieValidator()),validator)
        assertFalse(matcher.releaseDecision(mapped,torrent.copy(evidence=ReleaseEvidence("tt11737520"))).accepted)
    }
    @Test fun adapterRejectsWrongSeriesAndRetainsOnlyBoundedEpisodeFacts() {
        val body="""{"mappings":{"imdb_id":"tt0388629","type":"TV"},"titles":{"en":"One Piece"},"episodes":{"787":{"tvdbId":6039176,"absoluteEpisodeNumber":787,"airDate":"2017-05-07"},"S1":{"tvdbId":123,"absoluteEpisodeNumber":1,"airDate":"2017-05-07"}}}"""
        val adapter=AniZipMappingAdapter(AnimeMappingHttp { MetadataHttpResponse(200,body.toByteArray()) })
        assertEquals(1,adapter.fetch("tt0388629").episodes.size)
        assertEquals("IDENTITY_MISMATCH",adapter.fetch("tt11737520").status)
        assertEquals("UNAVAILABLE",AniZipMappingAdapter(AnimeMappingHttp { MetadataHttpResponse(503,byteArrayOf()) }).fetch("tt0388629").status)
    }
    @Test fun absoluteQueryUsesGenericSearchEvenWhenStructuredModeSelected() {
        val query=DiscoveryQuery("series",title.imdbId,title.title,1999,19,8,787)
        val plan=ProwlarrStructuredQueryStrategy().plan(query)
        assertEquals("One Piece 787",plan.query)
        assertEquals("ABSOLUTE_EPISODE",plan.reason)
    }
}
