# Domain model and invariants

This is the authoritative business contract for qualified production conversion. Proposed refinements are marked as such in the [release plan](release-0.2.0.md). See the [user guide](user-guide.md) for UI and the [evidence register](evidence/README.md) for profile-specific proofs.

## Concepts and identity

| Concept | Meaning |
| --- | --- |
| Source | Selected local regular file, observed canonical identity, size, last modification and SHA-256 when a proof is required; media properties and track layout |
| Draft | Discovered source inventory and editable effective settings, with no destination creation; stale discovery/analysis may not approve a new plan |
| Approved row / batch | Stable row identity/index, frozen source observation, exact destination, recipe and execution order |
| Recipe | Qualified encoder settings and quality target, independent audio and rendering policy; selected LUT path and fingerprint when applicable |
| Attempt | One sampled or full-file search/encoding effort, actual recipe and tool versions, elapsed time, coverage, outcome and available measurements |
| Candidate | Owned temporary file on destination volume, encoded then verified; not a published output |
| Evidence | Measured scope, model, frame counts, media checks, chroma, score and byte sizes attached to the exact source/candidate |
| Publication receipt | Versioned record of full-file eligibility stored with the result, including expected and measured frames, gates and effective recipe |
| Publication | Distinct atomic operation that makes a verified eligible candidate visible at the approved destination |
| Result / availability | Historical verdict and measures; present output observation is independent of historical publication |
| History | Durable approved plan, row decisions and attempts; a retry creates a new plan linked to its origin |

## Batch planning, ordering and recovery

Direct selections precede folder scans. Discover readable branches without following links; exclude owned temporary directories and nested shared output. Search by content uses bounded samples and reports unsupported or unreadable files. Reusing the inventory is permitted only while discovery scope is unchanged. Refresh before approving changed sources. A preview never creates output folders or hashes all sources. Collisions use case-insensitive Unicode NFC portable comparison; block duplicate source/output and file/directory conflicts. Every ready row occurs exactly once in approved execution order. Queue changes affect waiting order, not row identity, names or approved settings.

CPU conversion is sequential by row. Batch-level values and independently explicit/inherited per-row values produce the effective recipe. Preserve explicit choices even if equal to the defaults. Analysis uses the effective recipe, but a stale result is not approval. The approved plan and stored rows survive restart. Stop-after-current-row leaves pending work and stop-now requests interruption. An interruption while flushing a verified candidate before the publication link leaves the row eligible for explicit resume. Published outputs remain. A PREPARED row records the candidate byte length and SHA-256. Restore as published only if both match at the approved destination, as conflict for a different file, or as interrupted when the destination is absent and available. Keep PREPARED while it is unavailable. Original source identity is rechecked before conversion restarts. Older schemas retain their approved settings and recorded evidence. A matching legacy output establishes continuity with its recorded bytes. Producer-side linkage to the verification input remains unknown for records created before this check.

## Media contract

Currently AV1/MKV for qualified single progressive video-track profiles, at most one audio track. Qualify specific combinations, not just container extensions.

- MP4/MOV/Matroska/WebM SDR H.264, HEVC and VP9 qualified variants; initial AVI MPEG-4 Part 2 and ASF/WMV2 SDR 8-bit 4:2:0 archival profiles. Exact combinations and exceptions are in the [media evidence register](evidence/README.md#media-compatibility-and-fidelity). Qualified rotation, crop, VFR and fractional cadence exist for specific phone/QuickTime profiles. General HDR, interlacing, multiple tracks, arbitrary subtitles, unsupported pixels and unqualified metadata are refused with reason.
- SVT-AV1 for qualified 4:2:0 8/10-bit; libaom native AV1 Professional for 4:2:2 10-bit. Preserve native chroma sampling, depth, range, geometry and timing. For H.264 undeclared range apply limited-range default; yuvj420p corresponds to explicit full-range yuv420p values, not a range transform. Validate relative timelines and terminal frame duration with at most 1 ms tolerance for qualified container changes. Conflicting SDR transfer signals must be refused unless an explicit qualified interpretation is introduced.
- Preserve meaningful timecode tag and verified metadata archive for qualified QuickTime tmcd/mebx, Sony rtmd/nrtm and Pixel mett profiles; preserve packet descriptions, bytes, order and timing, including qualified zero-duration samples. ZIP attachments above 64 MiB use ordered parts of at most 64 MiB with total maximum 1.5 GiB; verify part identities and order. A readable tag and source metadata archive have different purposes. Qualified simple MP4 mov_text/tx3g text subtitle is remuxed and verified for event timing, language and dispositions; styled/unsupported variants refuse.
- Preserve original rendered signal by default. An explicit qualified 3D .cube choice for declared BT.709 matrix/range 4:2:2 10-bit transforms to limited-range Rec.709 YUV using a full-range Rec.709 RGB LUT output. Compare against identically transformed reference; fingerprint the LUT. Embedded Sony LUT is not automatically applied; preserve camera original and export an applicable LUT.
- Audio copy verifies codec, properties, packets and chronology. AUTO decodes supported AAC to FLAC or copies when verified; selected Pixel and other qualified AAC cases use verified copy. PCM is signed 24-bit mono or stereo; FLAC compares signed 24-bit PCM samples for known layouts up to 7.1. Sample count, rate, channel order, priming/padding, clipping and AV timing are checked. PCM with up to 24 meaningful bits remains sample-equivalent; AAC reference is decoded audio, not compressed bitstream. Legacy approved audio policy stays frozen.

## Quality and publication

Default target 95; alternatives 97 and 99 **VMAF points**, not a percentage of quality. Excerpts orient the search; never publish based on excerpts. Default descending recipe searches 38, 32, 26, 20, 14 (recipe-specific variations on qualified profiles, e.g. fractional cadence). SVT preset 8; libaom cpu-used 6 below UHD and 8 rapid/no-lookahead at UHD, with reduced resource use. A long UHD attempt can have a 24-hour limit. For >=12 s sample three 3-second excerpts (beginning/middle/end); shorter clips sample a central excerpt of up to 3 s. Weight excerpt scores by frame count. Try first adequate candidate then lower settings as needed; current qualified recipe is authoritative. Adaptive and history experiments are not active product policy.

`PublicationPolicy` requires all of the following:

1. Candidate strictly smaller in bytes than source.
2. Full-file VMAF with model `vmaf_v0.6.1`, every expected frame measured, valid score >= chosen target before rounding.
3. Qualified media checks (readability, frame count, dimensions/rendering, pixel/depth/range/color, timing, tracks, AV synchronization and metadata as announced) and full chroma proof (both Cb/Cr **minimum PSNR >=20 dB**, frame coverage).
4. Valid source, candidate, cancellation and destination checks before publication.

A weak local passage is diagnostic, not a separately qualified rejection threshold. The fifth percentile is the upper rank at 5% of ordered per-frame scores, floored to hundredths; weakest rolling window is about one second, bounded by clip duration, earliest on ties. Whole-file VMAF is a perceptual estimate, not guaranteed identical imagery. Report points and scope, and use actual model. [Counterexample and evidence](evidence/README.md#media-compatibility-and-fidelity).

## Preservation

Conversion reads the original. Owned staging is near the destination, with a preflight hard-link test and usable-space observation. The source fingerprint is checked before work and before publication. For a frozen batch, the workspace’s captured source identity (canonical path, available file key, size and timestamps from the same observation as its initial digest) must equal the approved row identity before any source proof is recorded or native conversion begins. Absent or mismatched identity refuses the row as `SOURCE_CHANGED`. Planning and the workspace share the mapping of filesystem attributes to observed identity. The comparison detects replacements that change the observation without adding a source digest pass.

Capture the staged candidate's identity and full SHA-256 before native full-file verification. Compare an independent observation and digest after verification and require the length reported by the verifier to match the observed length. These conditions must hold before recording an attempt's verification result. Persist that proof's digest in PREPARED before publication. Revalidate the same candidate bytes after PREPARED and before the final source identity check. Missing or changed proof blocks publication. Force the candidate and recheck its identity and staging ownership before using a non-overwriting hard link at the destination. An occupied destination, unsupported filesystem or cancellation before the link prevents publication. Cleanup touches only owned staging. The hard link makes a complete file visible in one operation. The surrounding path observations cannot detect every transient swap restored between checks and cannot make validation and link creation one atomic operation. See the [candidate proof evidence](evidence/lot-b-candidate-proof-2026-12-16.md) for the tested boundaries and limits.

Save the publication receipt in PREPARED with the verified candidate digest and result. Version 1 records the VMAF model and scope, expected and measured frame counts, passed media gates, and effective audio and rendering choices. It includes the qualified encoder recipe and preset when known. The same saved result already carries the target, CRF, score, byte lengths and chroma measurement with its applied floor. Together these fields record full-file eligibility under policy `full-file-vmaf-chroma-v1`. A successful link or matching recovery retains this receipt. An unpublished terminal result carries no publication receipt.

Original archive or Trash is a separate explicit confirmed action, only after source and output proofs are current. Verify archive copy before moving/removing source; preserve restore receipt. Trash is recoverable on qualified filesystems; otherwise refuse. Nothing automatically removes originals. Keep private state and export separate.

## Outcome and estimates

The result records the historical publication verdict and available measurements. A recognized, complete receipt establishes full-file eligibility at the time of conversion. Current output availability comes from the independent matched, missing, changed or unavailable observation, so only matching outputs count as available.

Potential saved bytes = sum of source bytes minus output bytes for verified, available outputs with known sizes. Weighted percentage = saved bytes / sum of covered initial bytes; no averaging percentages, no extrapolation, no division by zero. Classify source codec and effective display orientation, with unknown when not established. Separate unmeasured, refused and retained originals. Use raw precision before formatting; no double counting retries. A potential saving is not actual freed volume space. Record proof coverage and target conformity for each row; cumulative processing and wall duration are distinct. Missing measures remain unknown.

For the outcome projection, individual target compliance compares the stored, valid VMAF score against the exact approved per-row target without rounding. A disagreement with the recorded target makes compliance unknown. Published results with a complete receipt count toward proof coverage even if their outputs are now unavailable. Older records preserve their recorded scores, chroma and weakest passages. Full proof coverage is unknown when the receipt is absent or its version is unrecognized. PREPARED receipts only enter the published counts after successful publication or recovery.

Original-to-retain bytes represent known approved-plan source sizes for rows not covered by measured potential gain, not a claim that those sources still exist or that the filesystem occupies that much space. These are row-based sums, not a deduplicated physical inventory (duplicate references may be blocked plan rows). Unmeasured retained rows are counted separately. Aggregation is within one batch, never across retries; profile order is descending absolute measured savings with deterministic codec/orientation ties. Cumulative measured stage costs may be partial; persisted wall duration is unknown for the current batch schema and must not be inferred from stage costs or the latest-run checkpoint.

Draft size estimate is a range based only on qualified recipes and coverage. Sequential volume budget accounts for already retained earlier outputs and transient peaks; observed usable space is point-in-time. Estimation on a blocked destination may still be useful, but never substitutes for final preflight. Peaks between samples may be missed.

The shareable report excludes paths, names, fingerprints and media content; see [privacy](confidentialite.md). Detailed protocol and tests belong in [qualification](qualification.md).
