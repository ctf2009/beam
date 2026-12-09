package dev.beam

import dev.beam.matching.*

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class SeasonPackValidationTests {
    private val parser=BasicFilenameParser()
    private val single=SingleEpisodeValidation(parser,StrictEpisodeValidator(),BasicMovieValidator())
    private val packs=SeasonPackValidation(single,parser,StrictEpisodeValidator(),BasicMovieValidator())
    private val title=TitleMetadata("tt44974627","series","The Grand Tour",2026,null,"CINEMETA","tt44974627")
    private val episodes=listOf(EpisodeMetadata("tt44974627:1:2",title.imdbId,1,2,"Sweat, Sports Cars and Singapore",null),
        EpisodeMetadata("tt44974627:1:3",title.imdbId,1,3,"It's OK to Be Kei",null))
    private val content=MediaContent(title,episodes[1],episodes)
    private val release=ReleaseCandidate("test",1,"The.Grand.Tour.2026.S01.Complete.1080p.WEB.x265",999999,"a".repeat(40))
    private fun file(path:String)=ProviderFile(path,1234,"https://example.invalid/video")
    @Test fun recordedPremiumizePackMapsAllTenEpisodesWithoutArrayOrderAssumptions() {
        val recorded=tools.jackson.databind.json.JsonMapper.builder().build().readTree(
            javaClass.getResourceAsStream("/season-pack-files.json")!!)
        val series=TitleMetadata("tt0944947","series","Game of Thrones",2011,2019,"CINEMETA","tt0944947")
        val names=listOf("Winter Is Coming","The Kingsroad","Lord Snow","Cripples, Bastards, and Broken Things",
            "The Wolf and the Lion","A Golden Crown","You Win or You Die","The Pointy End","Baelor","Fire and Blood")
        val eps=names.mapIndexed { index,name -> EpisodeMetadata("tt0944947:1:${index+1}",series.imdbId,1,index+1,name,null) }
        val candidate=release.copy(rawTitle=recorded.path("releaseTitle").asText())
        val files=recorded.path("files").mapIndexed { index,row ->
            ProviderFile(row.path("path").asText(),row.path("size").asLong(),"https://example.invalid/recorded/$index") }
        val matches=packs.select(MediaContent(series,eps[1],eps),candidate,files)
        assertEquals((1..10).toSet(),matches.map { it.content.episode!!.episode }.toSet())
        val second=matches.single { it.content.episode!!.episode==2 }
        assertEquals(1209611721L,second.media.size)
        assertEquals("1080p",second.media.facts.resolution)
        assertEquals("BluRay",second.media.facts.sourceDetail)
        assertEquals("https://example.invalid/recorded/2",(second.file as ProviderFile).link)
    }
    @Test fun acceptsOnlyExplicitCorrectSingleSeasonReleases() {
        assertNotNull(packs.release(title,1,release.rawTitle))
        assertNotNull(packs.release(title,1,"The Grand Tour Season 1 Complete"))
        for(name in listOf("The Grand Tour S01-S02","The Grand Tour S01E03","The Grand Tour 2016 S01",
            "The Grand Tour S02","Another Show S01","The Grand Tour S01 02","The Grand Tour S01 Episodes 1-3"))
            assertNull(packs.release(title,1,name),name)
    }
    @Test fun mapsEachFileUsingItsOwnEpisodeMetadataAndNeverInventsEpisodes() {
        val result=packs.select(content,release,listOf(
            file("The.Grand.Tour.2026.S01/S01E02.Sweat.Sports.Cars.and.Singapore.1080p.WEB.x265.mkv"),
            file("Season 1/The.Grand.Tour.2026.S01E03.Its.OK.to.Be.Kei.1080p.WEB.x265.mkv"),
            file("Season 1/The.Grand.Tour.S01E04.1080p.WEB.x265.mkv"),
            file("Season 1/sample.S01E03.mkv"),file("Season 1/subtitles.srt")))
        assertEquals(listOf(2,3),result.map { it.content.episode!!.episode })
        assertEquals(listOf("Sweat, Sports Cars and Singapore","It's OK to Be Kei"),result.map { it.content.episode!!.title })
        assertTrue(result.all { it.media.infoHash==release.infoHash && it.media.facts.codec=="H.265" })
    }
    @Test fun rejectsConflictsInvalidPathsCombinedEpisodesAndDuplicateMatches() {
        for(path in listOf("The.Grand.Tour.S01E03.Opera.Art.and.Donuts.1080p.WEB.x265.mkv",
            "The.Grand.Tour.2016.S01E03.1080p.WEB.x265.mkv","Other.Show.S01E03.1080p.WEB.x265.mkv",
            "Season 2/S01E03.1080p.WEB.x265.mkv","Other.Show.S01/S01E03.1080p.WEB.x265.mkv",
            "Season 1/S01E02E03.1080p.WEB.x265.mkv","S01E02/S01E03.1080p.WEB.x265.mkv","../S01E03.mkv","Season 1/E03.mkv",
            "Season 1/S01E03.720p.WEB.x265.mkv"))
            assertTrue(packs.select(content,release,listOf(file(path))).isEmpty(),path)
        val a=file("S01E03.1080p.WEB.x265.mkv")
        val b=file("The.Grand.Tour.S01E03.1080p.WEB.x265.mkv")
        assertTrue(packs.select(content,release,listOf(a,b)).isEmpty())
        assertTrue(packs.select(content,release,listOf(a,a)).isEmpty())
        assertTrue(packs.select(content,release.copy(evidence=ReleaseEvidence("tt5712554")),listOf(a)).isEmpty())
        assertTrue(packs.select(content,release.copy(evidence=ReleaseEvidence(publishedAt="2016-12-07T00:00:00Z")),listOf(a)).isEmpty())
    }
}
