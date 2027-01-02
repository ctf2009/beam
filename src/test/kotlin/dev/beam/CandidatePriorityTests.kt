package dev.beam

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class CandidatePriorityTests {
    private fun candidate(label:String,size:Long?=null)=ReleaseCandidate("test",1,label,size,"a".repeat(40))
    private fun preferences()=StreamPreferences(null,emptySet(),emptySet(),1,true,3)
    @Test fun qualityRoundsPreserveDiversityAndDiscoveryTies() {
        val low=candidate("Example.720p.WEB");val high1=candidate("Example.2160p.WEB-A")
        val high2=candidate("Example.2160p.WEB-B");val medium=candidate("Example.1080p.WEB")
        assertEquals(listOf(high1,medium,low,high2),CandidatePriority.order(listOf(low,high1,high2,medium),preferences()))
    }
    @Test fun excludedHintsAreRetainedAfterEligibleAndUnknownCandidates() {
        val excluded=candidate("Example.2160p.CAM");val unknown=candidate("Example")
        val good=candidate("Example.1080p.WEB");val ambiguous=candidate("Example.1080p.720p.WEB")
        val result=CandidatePriority.order(listOf(excluded,unknown,good,ambiguous),preferences().copy(excludedSources=setOf("CAM")))
        assertEquals(listOf(good,unknown,ambiguous,excluded),result)
    }
    @Test fun fullModeAndPackSizesDoNotChangeAdmission() {
        val pack=candidate("Example.S01.1080p.WEB",999999999L);val episode=candidate("Example.S01E02.720p.WEB",100L)
        val original=listOf(episode,pack)
        assertSame(original,CandidatePriority.order(original,preferences().copy(fastResults=false)))
        assertEquals(listOf(pack,episode),CandidatePriority.order(original,preferences().copy(maxFileSizeBytes=1000L)))
    }
}
