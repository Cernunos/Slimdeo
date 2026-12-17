# Slimdeo 0.2.0-rc.1 physical acceptance

Use the frozen `Installable beta` bundles identified in the candidate PR. Complete one receipt on Windows 11 x64 and one on Ubuntu Desktop 24.04 amd64. Record exact package identity before installation. The [release gates](release-0.2.0.md#lot-c--release-candidate-and-release-gates-p0) and [qualification protocol](qualification.md#physical-candidate-instructions) define the required evidence.

## Identify and stage the candidate

1. Download the ZIP archive for your platform from the successful workflow linked in the candidate PR. Compare its SHA-256 with the value in the PR before extraction. Compare the installer and, on Windows, the app image with the frozen digest record and the SHA256SUMS in the bundle. Stop on any mismatch.
2. Use a standard desktop account with a fresh Slimdeo profile and a nonsynchronized local SSD with enough workspace. Stage the packages and authorized media copies. Keep the sources, outputs and manual exports in separate directories. Record local source digests privately and retain the same list for comparison. Note the OS build, CPU, memory, filesystem and available space.
3. Check package signing status against the candidate record and follow the [installation instructions](distribution.md). Keep system trust policies in effect. Record a blocked install with its exact message. Prepare OS dependencies before the disconnected test and leave Slimdeo unopened after installation.

On Windows, verify the archive first. Run the other checks from the extracted bundle directory.

```powershell
Get-FileHash -Algorithm SHA256 -LiteralPath '.\slimdeo-beta-windows-x64.zip'
Get-FileHash -Algorithm SHA256 -LiteralPath '.\Slimdeo-0.2.0.exe', '.\Slimdeo-windows-x64-app-image.zip'
Get-AuthenticodeSignature -LiteralPath '.\Slimdeo-0.2.0.exe' | Select-Object Status
```

On Ubuntu, verify the archive first. Run the other commands from the extracted bundle directory after confirming the archive hash.

```bash
sha256sum slimdeo-beta-ubuntu-24.04-amd64.zip
sha256sum -c SHA256SUMS
sudo apt install ./slimdeo_0.2.0_amd64.deb
```

Run the before/after digest checks from the parent of the private `sources` directory. Windows uses the same PowerShell session for both calls.

```powershell
function Get-SourceDigests {
    Get-ChildItem -LiteralPath '.\sources' -File -Recurse |
        ForEach-Object { Get-FileHash -Algorithm SHA256 -LiteralPath $_.FullName }
}
$Before = Get-SourceDigests
# After the batch
Compare-Object $Before (Get-SourceDigests) -Property Path, Hash
```

```bash
find ./sources -type f -print0 | sort -z | xargs -0 -r sha256sum > sources.before.sha256
# After the batch
find ./sources -type f -print0 | sort -z | xargs -0 -r sha256sum > sources.after.sha256
cmp sources.before.sha256 sources.after.sha256
```

An empty comparison with a successful command means that the paths and content digests match.

## Run on each target desktop

1. **First start with the network disconnected.** Disable Wi-Fi and disconnect Ethernet and any other active uplink on the test machine. Record the disconnected state before opening the app. Launch Slimdeo normally, check the frozen version and revision in **Help → About and diagnostics**, and record the bundled media engine. Use the same disconnected session for the short mixed batch.
2. **Short mixed batch.** Import authorized local copies of representative short clips, such as H.264 and HEVC with landscape and portrait display. Use the default CPU path at target VMAF 95, approve the plan and run to completion. Record the outcome and reason for each row, whole-file VMAF and byte counts where measured. Every published file must meet its approved VMAF target and be strictly smaller. Open the published files in an independent reader. Reconnect after recording the offline result.
3. **Long mixed batch with stop and resume.** Use representative long local copies across supported profiles with at least three eligible rows. Wait for one publication and active sampling, encoding or verification on the next row. Use **Stop now** and record the visible stage, result and time to settle. Close and reopen Slimdeo. Before choosing **Resume batch**, add a new, distinct sentinel file at a still-pending row’s approved destination. Record its digest. Resume the saved batch. Check that the already published output keeps its digest, the interrupted row can complete, the occupied destination is refused and preserved, and all other eligible rows retain their approved choices. Recheck every original digest. Confirm the finished batch has no abandoned workspace in its output directories. If a clip completes before the stop can be observed, repeat with a longer eligible copy.
4. **History, safety and controls.** Export the anonymized batch report, reopen the same result in history and compare verdicts, proof coverage and savings. Move aside a test output and confirm history shows its current unavailability while preserving the original verdict. Use separate disposable copies to exercise **Archive originals** and restore, and system Trash or Recycle Bin and restore. Verify the restored bytes. Exercise keyboard and focus, minimum supported window size, a long-label locale, keep-awake off and on, inhibitor release and normal sleep/wake on the target machine. Record observed progress during the long batch and a controlled disk or workspace constraint with temporary media as described in the qualification protocol.
5. **Upgrade and cleanup.** Remove the candidate package and install the checksum-verified public beta. In a separate test profile, prepare a partially completed batch. Upgrade to the same frozen candidate and verify the saved choices, completed output and pending queue. Complete the resumed batch and compare the private original and output digests. Exercise package removal and reinstall. On Windows check the EXE wizard in French and English. On Ubuntu check App Center or APT and package purge. Exercise **Clear all local data** only in the test profile and verify the samples, outputs and manual exports survive.

Keep logs, digests and paths for private samples on the test machine. Report only boolean equality for those digests. Attach anonymized exports, preparation or execution receipts and redacted screenshots when useful. Treat a missing observation as pending. Report the first failing step and preserve the anonymous receipts.

## Physical acceptance receipt

| Candidate identity | Windows 11 x64 | Ubuntu Desktop 24.04 amd64 |
| --- | --- | --- |
| Tester, local date, device and OS build |  |  |
| Candidate PR, workflow run and artifact ID |  |  |
| Git revision in launcher, Slimdeo version and tool versions |  |  |
| Verified archive SHA-256 |  |  |
| Verified installer SHA-256, signing status |  |  |
| Verified Windows app image SHA-256 |  | N/A |
| CPU, RAM, filesystem and available space |  |  |

| Physical observation | Windows result and evidence | Ubuntu result and evidence |
| --- | --- | --- |
| Fresh launch and short mixed conversion with uplinks disconnected | Pending | Pending |
| Short batch outcomes, full-file VMAF, size reductions and independent playback | Pending | Pending |
| Long mixed batch, visible activity, stop stage and duration, restart and same-batch resume | Pending | Pending |
| Original digests equal, first publication equal, occupied destination refused and preserved, workspace clean | Pending | Pending |
| History and anonymized export agree, missing output shown, archive and Trash restored | Pending | Pending |
| Keyboard, focus, minimum size, locale, controlled workspace and keep-awake/sleep behavior | Pending | Pending |
| Public beta upgrade, wizard or package manager, cleanup and reinstall with media and exports preserved | Pending | Pending |
| Overall decision and unresolved issues | Pending | Pending |
