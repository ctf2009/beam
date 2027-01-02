package dev.beam

import dev.beam.matching.BasicMovieValidator

/** Hints change admission order only. Actual file evidence still decides eligibility. */
internal object CandidatePriority {
    private val parser=BasicMovieValidator()
    private val resolutions=listOf("2160p","1080p","720p","480p","UNKNOWN")
    fun order(candidates:List<ReleaseCandidate>,preferences:StreamPreferences):List<ReleaseCandidate> {
        if(!preferences.fastResults)return candidates
        val groups=candidates.groupBy { candidate ->
            val facts=parser.technicalFacts(candidate.rawTitle)
            val excluded=facts!=null && (facts.source in preferences.excludedSources ||
                facts.resolution in preferences.excludedResolutions)
            (if(excluded)1 else 0) to resolutions.indexOf(facts?.resolution?:"UNKNOWN")
        }
        return buildList {
            for(penalty in 0..1) {
                val queues=groups.filterKeys { it.first==penalty }.toSortedMap(compareBy { it.second })
                    .values.map { ArrayDeque(it) }
                while(queues.any { it.isNotEmpty() }) {
                    for(queue in queues)repeat(minOf(preferences.maxStreamsPerResolution,queue.size)) {
                        add(queue.removeFirst())
                    }
                }
            }
        }
    }
}
