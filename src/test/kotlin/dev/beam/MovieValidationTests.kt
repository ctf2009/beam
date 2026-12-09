package dev.beam

import dev.beam.matching.*

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class MovieValidationTests {
    private val validator=BasicMovieValidator()
    private val title=TitleMetadata("tt0133093","movie","The Matrix",1999,null,"CINEMETA","tt0133093")
    private val candidate=ReleaseCandidate("prowlarr",1,"The.Matrix.1999.1080p.BluRay.x264-GROUP",2000,"a".repeat(40))
    private fun file(path:String,size:Long=1000)=ProviderFile(path,size,"https://cdn.example/secret/movie.mkv")
    @Test fun abbreviatedSingleVideoUsesVerifiedFolderAndIgnoresNonVideoAndExtras() {
        val target=title.copy(title="The Snowman and the Snowdog",startYear=2012)
        val release=candidate.copy(rawTitle="The.Snowman.and.the.Snowdog.2012.1080p.BluRay.x264-SONiDO")
        val folder=release.rawTitle+"[rarbg]/"
        val selected=validator.select(target,release,listOf(file(folder+"tsats_1080_son.mkv"),
            file(folder+"tsats_1080_son.nfo"),file(folder+"sample.mkv"),file(folder+"Extras/trailer.mp4")))!!
        assertEquals("1080p",selected.first.facts.resolution)
        assertEquals("DISC",selected.first.facts.source)
        assertEquals("H.264",selected.first.facts.codec)
        for(name in listOf("Other.Movie.2012.mkv","tsats_2013_son.mkv","tsats_s01e01.mkv",
            "tsats_720_son.mkv","tsats_web_son.mkv","tsats_x265_son.mkv","tsats_sequel.mkv"))
            assertNull(validator.select(target,release,listOf(file(folder+name))),name)
        assertNull(validator.select(target,release,listOf(file("tsats_1080_son.mkv"))))
        assertNull(validator.select(target,release,listOf(file(folder+"nested/tsats_1080_son.mkv"))))
        assertNull(validator.select(target,release,listOf(file(folder.replace("2012","2013")+"tsats_1080_son.mkv"))))
        assertNull(validator.select(target,release,listOf(file(folder+"tsats_1080_son.mkv"),file(folder+"unknown.mp4"))))
        assertNull(validator.select(target,release,listOf(file(folder+"tsats_1080_son.mkv"),file(folder+"unknown.mp4",0))))
        assertNull(validator.select(target,release,listOf(file(folder+"tsats_1080_son.mkv",0))))
        val toy=title.copy(title="Toy Story",startYear=1995)
        val toyRelease=candidate.copy(rawTitle="Toy.Story.1995.1080p.BluRay.x264-GROUP")
        assertEquals("DISC",validator.select(toy,toyRelease,listOf(file(toyRelease.rawTitle+"/ts_1080_group.mkv")))!!.first.facts.source)
    }
    @Test fun selectsMainMovieAndExtractsTechnicalFacts() {
        val selected=validator.select(title,candidate,listOf(file("The.Matrix.1999.1080p.BluRay.x264-GROUP.mkv"),file("Sample/sample.mkv"),file("readme.txt")))!!
        assertEquals(1000,selected.first.size)
        assertEquals("1080p",selected.first.facts.resolution)
        assertEquals("DISC",selected.first.facts.source)
        assertEquals("H.264",selected.first.facts.codec)
    }
    @Test fun rejectsWrongIdentityExtrasEpisodesAndAmbiguousFiles() {
        for(name in listOf("The.Matrix.Reloaded.2003.1080p.WEB.mkv","The.Matrix.2000.1080p.WEB.mkv","The.Matrix.1999.1080p.sample.mkv","The.Matrix.1999.1080p.S01E01.mkv","video.mkv","../The.Matrix.1999.mkv"))
            assertNull(validator.select(title,candidate,listOf(file(name))),name)
        assertNull(validator.select(title,candidate,listOf(file("The.Matrix.1999.1080p.mkv"),file("The.Matrix.1999.1080p.mp4"))))
        assertNull(validator.select(title,candidate,listOf(file("The.Matrix.1999.720p.mkv"))))
        assertNull(validator.select(title,candidate,listOf(file("The.Matrix.1999.mkv",0))))
        assertNull(validator.release(title,"The.Matrix.1080p.WEB"))
    }
    @Test fun numbersAndSourceWordsInTitleAreNotTechnicalTokens() {
        val cam=title.copy(title="Cam",startYear=2018)
        assertEquals("WEB",validator.release(cam,"Cam.2018.1080p.WEB-DL.x265")!!.source)
        val numeric=title.copy(title="1917",startYear=2019)
        assertNotNull(validator.release(numeric,"1917.2019.1080p.BluRay.x265"))
        assertNotNull(validator.select(title,candidate,listOf(file("The.Matrix.1080p.mkv"))))
    }
    @Test fun hashesAreNormalizedAndConflictingMagnetIsRejected() {
        val a="a".repeat(40)
        assertEquals(a,TorrentIdentity.hash(a.uppercase(),""))
        assertEquals(a,TorrentIdentity.hash("","magnet:?xt=urn:btih:${a.uppercase()}"))
        assertNull(TorrentIdentity.hash(a,"magnet:?xt=urn:btih:${"b".repeat(40)}"))
    }
    @Test fun apostrophesInsideWordsMatchReleaseFilenameVariantsWithoutWeakeningIdentity() {
        val release=candidate.copy(rawTitle="A Bug's Life 1998 1080p BluRay DD+ 7.1 x265-EDGE2020")
        val actual=file("A.Bugs.Life.1998.1080p.BluRay.DDP.7.1.H.265-EDGE2020.mkv",3291695003)
        for(name in listOf("A Bug's Life","A Bug’s Life","A Bugʼs Life","A Bugs Life")) {
            val target=title.copy(title=name,startYear=1998)
            assertNotNull(validator.select(target,release,listOf(actual)),name)
            assertNull(validator.select(target,release,listOf(file("A.Bugs.Life.1999.1080p.BluRay.x265.mkv"))))
            assertNull(validator.select(target,release,listOf(file("A.Bugs.Life.2.1998.1080p.BluRay.x265.mkv"))))
        }
    }
    @Test fun providerRejectsMalformedAvailabilityAndParsesMultipleFilesWithoutUsingLocation() {
        val p=PremiumizeClient();val a="a".repeat(40);val b="b".repeat(40)
        fun response(s:String)=MetadataHttpResponse(200,s.toByteArray())
        assertEquals(setOf(a),p.parseCached(response("""{"status":"success","response":[true,false]}"""),listOf(a,b)).hashes)
        for(body in listOf("""{"status":"success","response":[true]}""","""{"status":"success","response":["true",false]}""","""{"status":"error","response":[true,true]}"""))
            assertTrue(p.parseCached(response(body),listOf(a,b)).hashes.isEmpty())
        val files=p.parseFiles(response("""{"status":"success","location":"https://wrong.example/first","content":[{"path":"movie.mkv","size":123,"link":"https://cdn.example/movie"},{"path":"sample.mkv","size":"12","link":"https://cdn.example/sample"}]}"""))
        assertEquals(2,files.files.size);assertEquals("https://cdn.example/movie",files.files[0].link)
        assertEquals("INVALID_RESPONSE",p.parseFiles(response("""{"status":"success","content":[{"path":"x","size":1,"link":"javascript:alert(1)"}]}""")).status)
        assertEquals(3600,PremiumizeCachePolicy().linkCacheTtlSeconds)
    }
}
