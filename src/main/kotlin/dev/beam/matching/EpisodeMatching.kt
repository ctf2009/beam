package dev.beam.matching

import dev.beam.*

import org.springframework.stereotype.Component

enum class EpisodeMatchStatus { MATCH, MISMATCH, UNSUPPORTED, AMBIGUOUS }
enum class EpisodeMatchReason {
    EXACT_EPISODE, WRONG_SEASON, WRONG_EPISODE, UNRESOLVED_NUMBERING,
    CONFLICTING_NUMBERING, MULTI_EPISODE_UNSUPPORTED, UNSUPPORTED_SYNTAX,
    INVALID_PATH, SAMPLE_OR_EXTRA, NON_VIDEO, MULTIPLE_MATCHING_FILES, NO_MATCHING_FILE,
    TOO_MANY_FILES, INVALID_FILE_ID
}
enum class NumberingOrigin { FILENAME, DIRECTORY }
data class NumberingEvidence(val season: Int?, val episode: Int?, val origin: NumberingOrigin,
    val rule: String)
data class ParsedEpisodePath(val evidence: List<NumberingEvidence>, val problem: EpisodeMatchReason? = null)
data class EpisodeTarget(val season: Int, val episode: Int) {
    init { require(season in 0..9999 && episode in 1..9999) }
}
data class EpisodeMatch(val status: EpisodeMatchStatus, val reason: EpisodeMatchReason)

interface FilenameParser { fun parse(path: String): ParsedEpisodePath }
interface EpisodeValidator { fun validate(target: EpisodeTarget, parsed: ParsedEpisodePath): EpisodeMatch }

/** Deliberately small grammar. All evidence is retained; no first-match-wins fallback. */
@Component
class BasicFilenameParser : FilenameParser {
    private val paired = Regex("(?<![a-z0-9])(?:s([0-9]{1,4})[ ._-]*e([0-9]{1,4})|([0-9]{1,4})x([0-9]{1,4}))(?![0-9])", RegexOption.IGNORE_CASE)
    private val season = Regex("(?<![a-z0-9])s([0-9]{1,4})(?=e|[ ._-]|$)", RegexOption.IGNORE_CASE)
    private val episode = Regex("(?<![a-z0-9])e([0-9]{1,4})(?![0-9])", RegexOption.IGNORE_CASE)
    private val directorySeason = Regex("(?<![a-z0-9])(?:season[ ._-]*|s)([0-9]{1,4})(?=e[0-9]|[^a-z0-9]|$)", RegexOption.IGNORE_CASE)
    private val continuation = Regex("^[ ._]*(?:e|x|[-+&,~]|to\\b|thru\\b|and\\b)[ ._]*(?:s[0-9]{1,4}[ ._-]*e|e|x)?[ ._]*[0-9]", RegexOption.IGNORE_CASE)
    private val directoryRange = Regex("^[ ._]*(?:[-+&,~]|to\\b|thru\\b|and\\b)[ ._]*[0-9]", RegexOption.IGNORE_CASE)

    override fun parse(path: String): ParsedEpisodePath {
        if (path.isBlank() || path.length > 4096 || path.any { it.isISOControl() })
            return ParsedEpisodePath(emptyList(), EpisodeMatchReason.INVALID_PATH)
        val parts = path.replace('\\', '/').split('/')
        if (parts.size > 64 || parts.any { it.isBlank() || it == "." || it == ".." })
            return ParsedEpisodePath(emptyList(), EpisodeMatchReason.INVALID_PATH)
        val evidence = mutableListOf<NumberingEvidence>()
        var problem: EpisodeMatchReason? = null
        for (directory in parts.dropLast(1)) {
            directorySeason.findAll(directory).forEach {
                evidence += NumberingEvidence(it.groupValues[1].toInt(), null, NumberingOrigin.DIRECTORY, "SEASON_DIRECTORY")
                val tail = directory.substring(it.range.last + 1)
                if (directoryRange.containsMatchIn(tail))
                    problem = EpisodeMatchReason.UNSUPPORTED_SYNTAX
            }
        }
        val name = parts.last().substringBeforeLast('.', parts.last())
        fun checkSuffix(end: Int) {
            val tail = name.substring(end)
            if (continuation.containsMatchIn(tail)) problem = EpisodeMatchReason.MULTI_EPISODE_UNSUPPORTED
            else if (tail.firstOrNull()?.isLetterOrDigit() == true && problem == null)
                problem = EpisodeMatchReason.UNSUPPORTED_SYNTAX
        }
        val pairs = paired.findAll(name).toList()
        for (match in pairs) {
            val s = match.groupValues[1].ifEmpty { match.groupValues[3] }.toInt()
            val e = match.groupValues[2].ifEmpty { match.groupValues[4] }.toInt()
            evidence += NumberingEvidence(s, e, NumberingOrigin.FILENAME, "SEASON_EPISODE")
            checkSuffix(match.range.last + 1)
        }
        for (match in season.findAll(name)) {
            if (pairs.none { match.range.first in it.range })
                evidence += NumberingEvidence(match.groupValues[1].toInt(), null, NumberingOrigin.FILENAME, "SEASON_TOKEN")
        }
        for (match in episode.findAll(name)) {
            if (pairs.none { match.range.first in it.range }) {
                evidence += NumberingEvidence(null, match.groupValues[1].toInt(), NumberingOrigin.FILENAME, "EPISODE_TOKEN")
                checkSuffix(match.range.last + 1)
            }
        }
        return ParsedEpisodePath(evidence.toList(), problem)
    }
}

/** Validates identity only: title identity, cache availability and user preferences are separate. */
@Component
class StrictEpisodeValidator : EpisodeValidator {
    override fun validate(target: EpisodeTarget, parsed: ParsedEpisodePath): EpisodeMatch {
        val seasons = parsed.evidence.mapNotNull { it.season }.toSet()
        val episodes = parsed.evidence.mapNotNull { it.episode }.toSet()
        if (seasons.size > 1 || (episodes.size > 1 && parsed.problem != EpisodeMatchReason.MULTI_EPISODE_UNSUPPORTED))
            return EpisodeMatch(EpisodeMatchStatus.AMBIGUOUS, EpisodeMatchReason.CONFLICTING_NUMBERING)
        // A mismatch is terminal, never permission to try a more permissive validator.
        if (seasons.isNotEmpty() && target.season !in seasons)
            return EpisodeMatch(EpisodeMatchStatus.MISMATCH, EpisodeMatchReason.WRONG_SEASON)
        if (parsed.problem != null) return EpisodeMatch(EpisodeMatchStatus.UNSUPPORTED, parsed.problem)
        if (episodes.isNotEmpty() && target.episode !in episodes)
            return EpisodeMatch(EpisodeMatchStatus.MISMATCH, EpisodeMatchReason.WRONG_EPISODE)
        if (seasons.isEmpty() || episodes.isEmpty())
            return EpisodeMatch(EpisodeMatchStatus.UNSUPPORTED, EpisodeMatchReason.UNRESOLVED_NUMBERING)
        return EpisodeMatch(EpisodeMatchStatus.MATCH, EpisodeMatchReason.EXACT_EPISODE)
    }
}

/** An opaque provider file identity, deliberately without credential-bearing URLs. */
data class EpisodeFile(val id: String, val path: String)
data class EpisodeFileDecision(val fileId: String, val match: EpisodeMatch)
data class EpisodeSelection(val fileId: String?, val reason: EpisodeMatchReason,
    val decisions: List<EpisodeFileDecision> = emptyList())

@Component
class EpisodeFileSelector(private val parser: FilenameParser, private val validator: EpisodeValidator) {
    private val videoExtensions = setOf("mkv", "mp4", "m4v", "webm")
    private val extraToken = Regex("(?<![a-z0-9])(?:samples?|extras?|featurettes?|trailers?)(?![a-z0-9])", RegexOption.IGNORE_CASE)

    /** Caller must first validate the release's series identity and provider response. */
    fun select(target: EpisodeTarget, files: List<EpisodeFile>): EpisodeSelection {
        if (files.size > 2000) return EpisodeSelection(null, EpisodeMatchReason.TOO_MANY_FILES)
        if (files.any { it.id.isBlank() || it.id.length > 256 } || files.map { it.id }.toSet().size != files.size)
            return EpisodeSelection(null, EpisodeMatchReason.INVALID_FILE_ID)
        val decisions = files.map { file ->
            val parsed = parser.parse(file.path)
            val match = when {
                parsed.problem == EpisodeMatchReason.INVALID_PATH -> EpisodeMatch(EpisodeMatchStatus.UNSUPPORTED, parsed.problem)
                file.path.substringAfterLast('.', "").lowercase() !in videoExtensions -> EpisodeMatch(EpisodeMatchStatus.UNSUPPORTED, EpisodeMatchReason.NON_VIDEO)
                extraToken.containsMatchIn(file.path) -> EpisodeMatch(EpisodeMatchStatus.UNSUPPORTED, EpisodeMatchReason.SAMPLE_OR_EXTRA)
                else -> validator.validate(target, parsed)
            }
            EpisodeFileDecision(file.id, match)
        }
        val matches = decisions.filter { it.match.status == EpisodeMatchStatus.MATCH }
        return when (matches.size) {
            0 -> EpisodeSelection(null, EpisodeMatchReason.NO_MATCHING_FILE, decisions)
            1 -> EpisodeSelection(matches.single().fileId, EpisodeMatchReason.EXACT_EPISODE, decisions)
            else -> EpisodeSelection(null, EpisodeMatchReason.MULTIPLE_MATCHING_FILES, decisions)
        }
    }
}
