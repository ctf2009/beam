# Torrent identity resolution

Status: identity resolution shipped in 0.1.5; bounded parallel resolution added in 0.1.7.

Some Prowlarr indexers return a download link instead of an inline infohash or
magnet. EXT resolves these lazily; 1337x exposes magnets on detail pages.

1. Beam searches Prowlarr as usual and uses any valid inline hash first.
2. For a missing hash, Beam validates that the download URL belongs to the
   configured Prowlarr origin and the candidate's indexer download endpoint.
3. Beam checks an identity entry within `Indexer Cache`. Its key contains a
   SHA-256 digest of the credential-free download reference, not the URL or key.
4. On a miss, Beam requests Prowlarr with its current credential. A magnet
   redirect supplies the infohash; a torrent response supplies its exact bencoded
   info dictionary, whose SHA-1 identifies a v1 torrent. Video is not downloaded.
5. Successful hashes are cached for six hours, scoped to the Prowlarr connection
   revision. Failed resolutions are not cached. Candidate search responses also
   retain the resolved hashes through the existing Indexer Cache.
6. Normal matching, provider cached-only checks, file validation and preferences
   still apply. Resolving a hash does not establish identity or availability.

Requests have bounded response sizes, timeouts and global concurrency. Discovery
cancellation interrupts them. Completed candidates are published progressively;
an unfinished candidate does not discard already resolved candidates. Redirects
to arbitrary HTTP destinations are not followed and Prowlarr credentials are
never forwarded to another origin. Raw download URLs never enter candidate JSON,
logs or shared cache payloads. Beam admits at most twenty missing hashes per
indexer search response, in source order. Two request-owned workers resolve them
under a shared two-call limit. Completed hashes publish immediately even if an
earlier request is slow; the final candidate array retains its original order.
Cancellation interrupts and joins the owned workers. See
[discovery and Fast results priority](discovery-priority.md).

From v0.1.8, HTTP resolution allows six seconds per call. Prowlarr can pace
requests two seconds apart, so two in-flight calls may reach the former
four-second cutoff before a valid response arrives. The enclosing discovery
group still has its eight-second budget and cancels outstanding requests.
This changes the per-call allowance, not the overall request deadline or
concurrency limit.

Example: Prowlarr returns candidate `Example S01E03` with no hash and a download
URL. Beam requests that Prowlarr endpoint; it returns `302 Location:
magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567`. Beam stores only the
normalised hash under the hashed identity key, then passes that hash through the
existing provider flow. On a repeat request, no detail-page resolution is needed.
