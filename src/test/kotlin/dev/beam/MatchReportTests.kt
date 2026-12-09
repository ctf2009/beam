package dev.beam

import dev.beam.matching.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class MatchReportTests {
    private val expected=MediaContent(TitleMetadata("tt0133093","movie","The Matrix",1999,null,"CINEMETA","tt0133093"))
    private val candidate=ReleaseCandidate("test",null,"The.Matrix.1999.1080p.BluRay.x264",1000,"a".repeat(40))
    private val matcher=MovieContentMatcher(BasicMovieValidator())
    @Test fun reportKeepsMatchesAndIdentifiesRejectedFilesWithoutProviderUrls() {
        val movie=ProviderFile("The.Matrix.1999.1080p.BluRay.x264.mkv",1000,"https://synthetic.invalid/private")
        val report=matcher.matchFiles(expected,candidate,listOf(movie,ProviderFile("info.txt",10,"https://synthetic.invalid/info")))
        assertEquals(1,report.matchedFiles.size);assertSame(movie,report.matchedFiles.single().file)
        assertEquals(listOf(FileRejection(1,MatchRejection.NON_VIDEO)),report.rejectedFiles)
        assertNull(report.releaseRejection)
    }
    @Test fun malformedHashAndDuplicateInventoryAreExplicit() {
        val invalid=ReleaseCandidate("test",null,candidate.rawTitle,1000,"bad")
        assertEquals(MatchRejection.INVALID_INFOHASH,matcher.releaseDecision(expected,invalid).rejection)
        val file=ProviderFile("The.Matrix.1999.1080p.BluRay.x264.mkv",1000,"https://synthetic.invalid/private")
        assertEquals(MatchRejection.DUPLICATE_FILE_PATH,matcher.matchFiles(expected,candidate,listOf(file,file)).inventoryRejection)
        assertEquals(MatchRejection.INVALID_FILE_COUNT,matcher.matchFiles(expected,candidate,emptyList()).inventoryRejection)
    }
}
