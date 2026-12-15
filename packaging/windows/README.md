# Windows installer wizard

The same EXE contains French and English translations. Windows display locale selects French or the English fallback. package.py provides WiX fragments, translations and illustrations to jpackage and builds the language detector with MSVC x64 and Windows SDK.

`--license-file` loads the WiX UI extension; Slimdeo uses system dialogs for errors/open files and retains the license in installed files. The wizard proceeds from welcome to confirmation.

Check resource generation from the repository root with `PYTHONPATH=packaging python3 -m unittest windows.test_resources`. Windows WiX validates the MSI structure.

On an interactive Windows desktop without Slimdeo installed, test the exact EXE welcome labels and Cancel, closure, original installer hash and absence of installation. `-Screenshot` verifies illustration colors and saves a PNG using window rendering or screen capture fallback.

```powershell
powershell.exe -NoProfile -File packaging/windows/qualify_ui.ps1 -Installer C:\test\Slimdeo-0.1.1.exe -Screenshot C:\test\slimdeo-welcome.png
```

Use `-Language fr` or `-Language en` to test both translations of the same EXE. This complements silent installation. Install/Open Slimdeo, keyboard and SmartScreen/default download should be checked separately on physical Windows. See [distribution](../../docs/distribution.md) and [qualification](../../docs/qualification.md).
