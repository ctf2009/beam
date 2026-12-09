package dev.beam

import dev.beam.matching.*

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class EpisodeMatchingTests {
    private val parser = BasicFilenameParser()
    private val validator = StrictEpisodeValidator()
    private val selector = EpisodeFileSelector(parser, validator)
    private val target = EpisodeTarget(1, 2)
    private fun match(path: String) = validator.validate(target, parser.parse(path))

    @Test fun explicitFormsAndDirectoryContext() {
        listOf("Show.S01E02.mkv", "show.s1e2.mp4", "Show.S01.E02.mkv", "Show.1x02.mkv",
            "Season 01/Show.E02.mkv", "S01/Show.E02.mkv", "Season 01\\Show.E02.mkv").forEach {
            assertEquals(EpisodeMatchStatus.MATCH, match(it).status, it)
        }
        val parsed = parser.parse("Season 01/Show.E02.mkv")
        assertEquals(NumberingOrigin.DIRECTORY, parsed.evidence.first().origin)
        assertEquals(NumberingOrigin.FILENAME, parsed.evidence.last().origin)
    }

    @Test fun wrongAndConflictingNumberingAreTerminal() {
        assertEquals(EpisodeMatchReason.WRONG_EPISODE, match("Show.S01E20.mkv").reason)
        assertEquals(EpisodeMatchReason.WRONG_SEASON, match("Show.S02E02.mkv").reason)
        listOf("Season 01/Show.S02E02.mkv", "Season 01/Season 02/Show.E02.mkv",
            "Show.S01E02.S02E02.mkv", "Show.S02.COMPLETE/Show.S01E02.mkv").forEach {
            assertEquals(EpisodeMatchStatus.AMBIGUOUS, match(it).status, it)
        }
    }

    @Test fun combinedEpisodesNeverBecomeSingleMatches() {
        listOf("S01E01E02", "S01E02E03", "S01E01-E03", "S01E02-03", "S01E02+03",
            "S01E02 & E03", "1x02x03", "1x02-03", "S01E02~04", "S01E02 E03", "S01E02 to E04").forEach {
            assertEquals(EpisodeMatchReason.MULTI_EPISODE_UNSUPPORTED, match("Show.$it.mkv").reason, it)
        }
        assertEquals(EpisodeMatchStatus.UNSUPPORTED, match("Show.S01E02v2.mkv").status)
        assertEquals(EpisodeMatchStatus.UNSUPPORTED, match("Show.S01E02a.mkv").status)
    }

    @Test fun unknownNamingIsNotGuessed() {
        listOf("Show.E02.mkv", "Season 01/02.mkv", "Show.The.Kingsroad.mkv", "Show.S01.mkv",
            "Show.2011.04.24.mkv", "Show.014.mkv", "Show.S00001E02.mkv", "Show.S01E00002.mkv",
            "Season 01-02/Show.S01E02.mkv").forEach {
            assertNotEquals(EpisodeMatchStatus.MATCH, match(it).status, it)
        }
        assertEquals(EpisodeMatchStatus.MATCH, validator.validate(EpisodeTarget(0, 2), parser.parse("Show.S00E02.mkv")).status)
        assertEquals(EpisodeMatchReason.WRONG_SEASON, match("Show.S00E02.mkv").reason)
    }

    @Test fun realPackOrderDoesNotAffectSelection() {
        // Sanitised live Premiumize path fixture; no provider links or credentials.
        val episodes = listOf(8 to "The.Pointy.End", 5 to "The.Wolf.And.The.Lion", 2 to "The.Kingsroad",
            6 to "A.Golden.Crown", 4 to "Cripples.Bastards.And.Broken.Things", 3 to "Lord.Snow",
            1 to "Winter.Is.Coming", 9 to "Baelor", 7 to "You.Win.Or.You.Die", 10 to "Fire.And.Blood")
        val files = episodes.map { (number, title) -> EpisodeFile("file-$number",
            "Game.of.Thrones.S01.1080p.BluRay.x264-RiPRG/Game.Of.Thrones.S01E${number.toString().padStart(2, '0')}.$title.mkv") }
        for (rotation in files.indices) {
            val reordered = files.drop(rotation) + files.take(rotation)
            assertEquals("file-2", selector.select(target, reordered).fileId)
        }
        assertEquals("file-2", selector.select(target, files.reversed()).fileId)
    }

    @Test fun singleFilesAndMultipleMatchesReceiveTheSameRules() {
        assertNull(selector.select(target, listOf(EpisodeFile("wrong", "Show.S01E03.mkv"))).fileId)
        assertEquals(EpisodeMatchReason.NO_MATCHING_FILE, selector.select(target, emptyList()).reason)
        val files = listOf(EpisodeFile("a", "Show.S01E02.mkv"), EpisodeFile("b", "Show.S01E02.mp4"))
        assertEquals(EpisodeMatchReason.MULTIPLE_MATCHING_FILES, selector.select(target, files).reason)
        assertNull(selector.select(target, files).fileId)
    }

    @Test fun fileEligibilityUsesBoundedTokensAndAnExplicitAllowlist() {
        val files = listOf(EpisodeFile("sample", "Sample/Show.S01E02.mkv"),
            EpisodeFile("extra", "Extras/Show.S01E02.mkv"), EpisodeFile("sub", "Show.S01E02.srt"),
            EpisodeFile("good", "Example.Show.S01E02.MKV"))
        val result = selector.select(target, files)
        assertEquals("good", result.fileId)
        assertEquals(EpisodeMatchReason.SAMPLE_OR_EXTRA, result.decisions[0].match.reason)
        assertEquals(EpisodeMatchReason.NON_VIDEO, result.decisions[2].match.reason)
        assertEquals("good", selector.select(target, listOf(EpisodeFile("good", "Sampler.Show.S01E02.mkv"))).fileId)
    }

    @Test fun inputBoundsFailClosed() {
        listOf("", "../Show.S01E02.mkv", "Season 01//Show.E02.mkv", "a".repeat(4097),
            "Show.S01E02\u0000.mkv", "folder/".repeat(64) + "Show.S01E02.mkv").forEach {
            assertEquals(EpisodeMatchReason.INVALID_PATH, parser.parse(it).problem, it.take(50))
        }
        assertEquals(EpisodeMatchReason.TOO_MANY_FILES, selector.select(target, List(2001) { EpisodeFile("$it", "S01E02.mkv") }).reason)
        assertEquals(EpisodeMatchReason.INVALID_FILE_ID, selector.select(target, listOf(EpisodeFile("", "S01E02.mkv"))).reason)
        assertEquals(EpisodeMatchReason.INVALID_FILE_ID, selector.select(target, List(2) { EpisodeFile("same", "S01E02.mkv") }).reason)
        assertThrows(IllegalArgumentException::class.java) { EpisodeTarget(-1, 2) }
    }

    @Test fun parserImplementationCanChangeWithoutChangingPolicy() {
        val alternate = object : FilenameParser {
            override fun parse(path: String) = ParsedEpisodePath(listOf(NumberingEvidence(2, 2, NumberingOrigin.FILENAME, "ALTERNATE")))
        }
        val result = EpisodeFileSelector(alternate, validator).select(target, listOf(EpisodeFile("file", "opaque.mkv")))
        assertNull(result.fileId)
        assertEquals(EpisodeMatchReason.WRONG_SEASON, result.decisions.single().match.reason)
    }
}
