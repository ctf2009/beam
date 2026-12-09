package dev.beam

import dev.beam.matching.*

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class SingleEpisodeValidationTests {
    private val validator=SingleEpisodeValidation(BasicFilenameParser(),StrictEpisodeValidator(),BasicMovieValidator())
    private val title=TitleMetadata("tt0944947","series","Game of Thrones",2011,null,"CINEMETA","tt0944947")
    private val target=EpisodeTarget(1,2)
    private val name="Game.of.Thrones.S01E02.1080p.BluRay.x264-GROUP"
    private val candidate=ReleaseCandidate("prowlarr",1,name,1000,"a".repeat(40))
    private fun file(path:String="$name.mkv",size:Long=1000)=ProviderFile(path,size,"https://example.invalid/file")
    @Test fun upstreamEvidenceRejectsContradictionsWithoutPretendingMissingEvidenceIsProof() {
        val reboot=title.copy(imdbId="tt44974627",title="The Grand Tour",startYear=2026)
        fun c(id:String?=null,date:String?=null)=candidate.copy(evidence=ReleaseEvidence(id,date))
        assertEquals(SeriesIdentityConflict.DIFFERENT_IMDB_ID,validator.conflict(reboot,c("tt5712554")))
        assertEquals(SeriesIdentityConflict.PREDATES_SERIES,validator.conflict(reboot,c(date="2016-12-07T05:49:50Z")))
        assertEquals(SeriesIdentityConflict.PREDATES_SERIES,validator.conflict(reboot,c("tt44974627","2016-12-07T05:49:50Z")))
        assertNull(validator.conflict(reboot,c(date="2025-01-01T00:00:00Z")))
        assertNull(validator.conflict(reboot,c(date="2026-12-01T00:00:00Z")))
        assertNull(validator.conflict(reboot,c(date="0001-01-01T00:00:00Z")))
        assertNull(validator.conflict(reboot,c(date="invalid")))
        assertNull(validator.conflict(reboot,c()))
        assertNull(validator.conflict(reboot.copy(startYear=null),c(date="2016-12-07T05:49:50Z")))
    }
    @Test fun grandTourEpisodeTitleConflictsAreRejectedInBothReleaseAndFile() {
        val reboot=TitleMetadata("tt44974627","series","The Grand Tour",2026,null,"CINEMETA","tt44974627")
        val episode=EpisodeTarget(1,3)
        val generic="The.Grand.Tour.S01E03.2160p.10bit.WEBRip.6CH.x265.HEVC-PSA"
        val wrong=generic.replace("S01E03.","S01E03.Opera.Art.and.Donuts.")
        val correct=generic.replace("S01E03.","S01E03.Its.OK.to.Be.Kei.")
        val expected="It's OK to Be Kei"
        assertNull(validator.release(reboot,episode,wrong,expected))
        assertNull(validator.select(reboot,episode,candidate.copy(rawTitle=generic),listOf(file("$wrong.mkv")),expected))
        assertNotNull(validator.select(reboot,episode,candidate.copy(rawTitle=generic),listOf(file("$correct.mkv")),expected))
        assertNotNull(validator.release(reboot,episode,correct.replace("Its","IT’S"),expected))
        assertNull(validator.release(reboot,episode,correct.replace("S01E03","S01E02"),expected))
        assertNull(validator.release(reboot,episode,correct.replace(".S01",".2016.S01"),expected))
        assertNull(validator.release(reboot,episode,correct.replace("Kei.","Kei.Extra.Words."),expected))
        assertNull(validator.select(reboot,episode,candidate.copy(rawTitle=wrong),listOf(file("$correct.mkv")),expected))
    }
    @Test fun episodeNamesAreNotFuzzyMatchedOrUsedInsteadOfNumbering() {
        assertNotNull(validator.release(title,target,name.replace("S01E02.","S01E02.The.Kingsroad."),"The Kingsroad"))
        assertNull(validator.release(title,target,name.replace("S01E02.","S01E02.Kingsroad."),"The Kingsroad"))
        assertNull(validator.release(title,target,name.replace("S01E02.","The.Kingsroad."),"The Kingsroad"))
    }
    @Test fun exactEpisodeWithOptionalYearUnpaddedAndAlternateNumbering() {
        for(token in listOf("S01E02","S1E2","1x02")) {
            val n=name.replace("S01E02",token)
            assertNotNull(validator.release(title,target,n),n)
            assertNotNull(validator.select(title,target,candidate.copy(rawTitle=n),listOf(file("$n.mkv"))),n)
        }
        assertNotNull(validator.release(title,target,name.replace(".S01", ".2011.S01")))
        assertNull(validator.release(title,target,name.replace(".S01", ".2012.S01")))
        val selected=validator.select(title,target,candidate,listOf(file(),file("sample.mkv"),file("readme.nfo")))!!
        assertEquals("1080p",selected.first.facts.resolution)
        assertEquals("DISC",selected.first.facts.source)
        assertEquals("H.264",selected.first.facts.codec)
    }
    @Test fun rejectsWrongIdentityPacksCombinedEpisodesAndUnknownFilenames() {
        for(n in listOf(name.replace("Thrones","Thrones.Other"),name.replace("S01E02","S01"),
            name.replace("S01E02","S01E03"),name.replace("S01E02","S02E02"),
            name.replace("S01E02","S01E02E03"),name.replace("S01E02","S01E02-E03"),
            name.replace("S01E02","S01E02.Complete"))) assertNull(validator.release(title,target,n),n)
        for(path in listOf("random.mkv","S01E02.mkv",name.replace("Game.of.Thrones","Another.Show")+".mkv",
            name.replace("S01E02","S01E03")+".mkv","Season.2/$name.mkv","Season.1/$name.mkv",
            "../$name.mkv",name.replace("S01E02","S01E03")+"/$name.mkv",
            name.replace("1080p","720p")+".mkv",name.replace("x264","x265")+".mkv"))
            assertNull(validator.select(title,target,candidate,listOf(file(path))),path)
        assertNull(validator.select(title,target,candidate,listOf(file(),file(name.replace("S01E02","S01E03")+".mkv"))))
        assertNull(validator.select(title,target,candidate,listOf(file(),file("unknown.mp4",0))))
        assertNull(validator.select(title,target,candidate,listOf(file(size=0))))
        assertNull(validator.select(title,target,candidate,listOf(file(),file())))
    }
}
