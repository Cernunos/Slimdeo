# Assistant d’installation Windows

Le script `package.py` fournit à `jpackage` le fragment `ui.wxf`, les libellés de l’assistant et les illustrations générées à partir de l’icône Slimdeo. Le français est utilisé par défaut. L’option `--installer-language en` sélectionne l’assistant anglais au moment de la construction. L’application continue à choisir sa langue à l’ouverture.

`--license-file` charge l’extension d’interface WiX dans `jpackage`. L’assistant Slimdeo utilise ses dialogues système pour les erreurs et fichiers déjà ouverts. Il conserve la licence dans les fichiers installés et passe directement de l’accueil à la confirmation d’installation.

Depuis la racine du dépôt, lancer `PYTHONPATH=packaging python3 -m unittest windows.test_resources` pour vérifier la génération des deux langues et les ressources du fragment. La compilation et le contrôle de cohérence MSI s’exécutent sous Windows avec WiX.

Sur un bureau Windows interactif sans Slimdeo installé, le script suivant ouvre l’EXE exact, vérifie les libellés de l’accueil et choisit **Annuler**. Il vérifie ensuite la fermeture du paquet, l’empreinte de l’EXE et l’absence d’installation. L’option `-Screenshot` vérifie les couleurs de l’illustration et écrit la capture dans un nouveau PNG. Elle demande directement le rendu de la fenêtre à Windows. Si le rendu ne contient pas l’illustration attendue, elle essaie de capturer la fenêtre depuis l’écran.

```powershell
powershell.exe -NoProfile -File packaging/windows/qualify_ui.ps1 -Installer C:\recette\Slimdeo-0.1.1.exe -Language fr -Screenshot C:\recette\accueil-slimdeo.png
```

Cette exécution s’ajoute à la recette silencieuse. Le parcours **Installer** puis **Ouvrir Slimdeo**, la navigation au clavier et un téléchargement soumis à SmartScreen se vérifient séparément sur un poste Windows 11 de recette.

[Ressources de jpackage](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jpackage.html#jpackage-resource-directory) · [Validation des dialogues MSI](https://learn.microsoft.com/windows/win32/msi/ice20)
