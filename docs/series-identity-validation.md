# Series identity validation

The consolidated rules, examples, missing-evidence behaviour and Comet comparison are in
[BookStack validation reference](https://bookstack.example-tailnet.ts.net/link/485), with an HTML
source copy in [series-validation-rules.html](series-validation-rules.html).

Correction deployed to example-host on 2 December 2026. The live service now uses v3.
See the [Validation chapter](https://bookstack.example-tailnet.ts.net/books/beam/chapter/validation)
and [Grand Tour worked example](https://bookstack.example-tailnet.ts.net/link/484).

## Confirmed defect

Stremio requested `series/tt44974627:1:3`: The Grand Tour (2026),
"It's OK to Be Kei". The live metadata parent and episode were correct.
The generic search `The Grand Tour S01E03` also found original-series releases.
The cached file `The.Grand.Tour.S01E03.Opera.Art.and.Donuts.2160p.10bit.WEBRip.6CH.x265.HEVC-PSA.mkv`
was accepted because the previous validator checked the series name and numbers but
ignored the embedded episode title. This is a matching defect, not an IMDb-ID or TLS defect.

## Local correction

Prowlarr candidates retain `ReleaseEvidence(imdbId, publishedAt)` from the response, never
from the request. Zero/malformed IDs are unknown; valid IDs are normalised with the tt prefix.
Valid timestamps are normalised to UTC. For series, a different IMDb ID rejects the candidate.
A publication year older than `series.startYear - 1` also rejects it, unless before 1900
(unusable/default date). The preceding calendar year allows previews/date discrepancies.
This heuristic can falsely reject bad upstream dates; recent reuploads can still pass.
Matching IDs and recent dates never override filename conflicts or prove a match alone.
Selected series files preserve evidence in Torrent Cache and reconstructed candidates retain it.
Movies do not apply the new evidence gate.

Live read-only searches returned 22 candidates for `The Grand Tour S01E03`, including
the wrong PSA file dated `2016-12-07T05:49:50Z`, with `imdbId: 0`. The date rejects it for
the 2026 target before Premiumize calls. Both enabled indexers advertise q/season/ep for TV,
not IMDb. Year-specific, episode-title and `{imdbid:44974627}{season:1}{episode:3}` searches
returned zero candidates. No desired playable copy was established. Sanitised evidence:
`.local/series-identity-probe.jsonl`.

The content matcher passes the expected episode title to release and file validation.
For both names, the text after the season/episode marker and before the first bounded
technical token is treated as an embedded episode title. Normalisation uses Unicode NFKC,
case folding, separator folding and removal of apostrophes between letters.
An embedded title that differs from a nonblank metadata title is rejected.

Technical boundaries include resolution, WEB/WEB-DL/WEBRip, BluRay, BDRip/BRRip,
HDTV, DVDRip, REMUX, x264/x265/H264/H265, HEVC, AV1, common service tags, AAC/DDP/DTS,
HDR/SDR and bit depth. This is a bounded grammar, not a general release-name parser.
An unsupported tag before the first recognised technical token may cause a conservative
rejection. Alternate or translated episode names are not fuzzy matched.

All existing checks remain: exact series prefix, correct explicit series start year,
exact single-episode numbering, one main video, valid path/size, and consistent technical facts.
The year is the **series start year**, not the individual episode's broadcast year.
An episode name never replaces missing or incorrect numbering. A matching year does not
override a conflicting episode name.

| Release/file evidence | Decision |
| --- | --- |
| S01E03 + Opera.Art.and.Donuts | Reject for the new series episode |
| S01E03 + Its.OK.to.Be.Kei | Accept identity if all other checks pass |
| Correct title but S01E02 | Reject |
| Explicit 2016 series year | Reject for the 2026 target |
| Only show title + S01E03 + technical tags | Still accepted by current local code; ambiguity policy pending |
| Metadata episode title missing | No episode-name comparison possible; existing checks still apply |

## Cache correction

The local matcher version is `single-episode-v3`. Provider cache sessions incorporate it
into both shared `Torrent Cache` and encrypted `User Torrent Cache` versions. The raw
`Indexer Cache` version also changes. Old v1/v2 rows become misses, including long-lived
private entries from the 365-day expiry experiment. They are not deleted by this change.
Movie versions and the metadata cache are unchanged.

## Open decision

With neither year nor episode title, two same-name series cannot be distinguished from
the filename. Requiring positive year/title evidence would avoid this ambiguity but
exclude many ordinary releases. The user has been asked to choose this trade-off;
the implementation must not be described as solving every same-name-series collision.

## Verification

Unit regressions cover the observed wrong filename, matching punctuation/case variants,
wrong numbering/year and conflicts in either release or provider filename. The Spring
pipeline regression supplies a wrong and correct candidate, seeds old v1 private/shared
caches, and verifies only the correct file survives and the repeat request uses the new cache.
These are synthetic tests grounded in observed evidence, not a new live playback test.

Full build: 96 tests, 95 passed, one optional live test skipped; frontend typecheck/build passed.
Integration coverage confirms old dated candidates are excluded from cache/check, evidence
survives shared cache reuse, and corrected private results exclude wrong episode files.
