# Installation and distribution

## Public channels and status

As of the planning baseline (15 December 2026), GitHub has [0.1.6 beta](https://github.com/Cernunos/Slimdeo/releases/tag/v0.1.6-beta.1), unsigned Windows EXE and Ubuntu amd64 DEB, checksums and corresponding media sources. The Microsoft Store listing was observed on 13 December; the initial MSIX was built from `edccc97442ba0d6260489101916b3b7bbf455735`, before keep-awake, using reserved identity `Cernunos.Slimdeo` and Store version 1.0.0.0. Do not confuse that package with the future 0.2.0. [Store listing](https://apps.microsoft.com/detail/9NVKMW8DTQ3N?hl=en-US&gl=US). The [evidence register](evidence/README.md#distribution-and-platforms) records historical package receipts.

Windows: install from the Store or download the exact EXE from GitHub. Verify `Get-FileHash .\Slimdeo-0.1.6.exe -Algorithm SHA256` against release SHA256SUMS; unsigned beta may trigger SmartScreen, never misrepresent it as signed. Use Start to launch. To remove, close and uninstall in Installed apps. To clear local data first, use Help → Clear all local data (beta: Attempt journal → Clear local data).

Ubuntu 24.04 amd64: download the DEB, open it with App Center or use:

```bash
sha256sum slimdeo_0.1.6_amd64.deb
sudo apt install ./slimdeo_0.1.6_amd64.deb
# after optionally clearing local app state, close the app:
sudo apt purge slimdeo
```

Compare checksums against the release. Both channels include runtime and media tools; conversion offline. Videos and manually exported reports survive removal. See [privacy](confidentialite.md).

## Build exact packages

Build the [private media payload](../packaging/media/README.md) for each target with pinned sources. Use JDK 25, Python 3, Maven Wrapper and jpackage; Windows also requires WiX, MSVC x64 and Windows SDK.

```bash
python3 packaging/package.py --type deb --media-dir target/private-media-linux/payload
# Windows (from PowerShell)
python packaging/package.py --type exe --media-dir target/private-media-windows/payload
```

Default output target/package. The packaging script records source revision and numeric package version; RC tag/qualifier and exact SHA identify a candidate independently of numeric installer version. Emit package digests after signing, corresponding sources, legal notices, build inventory and component SBOM. The qualified embedded media build excludes GPL, nonfree and network features; the external GPL development/AMF tool is not an embedded production binary. See [third-party notices](../THIRD_PARTY_NOTICES.md).

## Microsoft Store

Use Partner Center reserved package Name, Publisher and Publisher Display Name, plus a valid increasing four-component Store version (distinct from internal software version). Build the MSIX using `packaging/store/build.py` from the exact qualified app image. A sample **test identity only**:

```powershell
python packaging/store/build.py `
  --app-image target/beta-build/images/Slimdeo `
  --name Cernunos.Slimdeo.Test `
  --publisher 'CN=Slimdeo Packaging Test' `
  --publisher-display-name 'Slimdeo Packaging Test' `
  --version 1.0.0.0 `
  --output target/store-validation/Slimdeo-test.msix
```

CI validates structure, manifest, bin/runtime/media, MakeAppx and a signed test installation; Windows Arm via x64 emulation does not prove a native Windows x64 Store installation. Use production identity only with authorized values. Prepare product listing, [stable privacy URL](https://github.com/Cernunos/Slimdeo/blob/main/docs/confidentialite.md), AGPL and corresponding media sources, certification notes about runFullTrust JavaFX/native processes and a safe test clip. Submit, wait for certification and test the actual Store-signed package with a standard account; qualify upgrade from unpackaged EXE separately. See [Microsoft MSIX requirements](https://learn.microsoft.com/en-us/windows/apps/publish/publish-your-app/msix/app-package-requirements).

For direct signed EXE, qualify final signed/timestamped binary using `signtool verify /pa /all /tw /v <installer>`, correct publisher and SHA-256, then run with SmartScreen enabled. Examine legitimate signing options separately, never bypass security policies.

## Release evidence

Use the [qualification protocol](qualification.md) for physical install, upgrade, offline first use, data migration, removal, keyboard, keep-awake and exact artifacts. [0.2.0 release plan](release-0.2.0.md) owns gates. Snap/Flatpak and additional platforms are deferred in [roadmap](roadmap.md).
