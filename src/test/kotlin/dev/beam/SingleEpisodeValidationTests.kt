package dev.beam

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class SingleEpisodeValidationTests {
    private val validator=SingleEpisodeValidation(BasicFilenameParser(),StrictEpisodeValidator(),BasicMovieValidator())
    private val title=TitleMetadata("tt0944947","series","Game of Thrones",2011,null,"CINEMETA","tt0944947")
    private val target=EpisodeTarget(1,2)
    private val name="Game.of.Thrones.S01E02.1080p.BluRay.x264-GROUP"
    private val candidate=ReleaseCandidate("prowlarr",1,name,1000,"a".repeat(40))
    private fun file(path:String="$name.mkv",size:Long=1000)=ProviderFile(path,size,"https://example.invalid/file")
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
