# Assistant d’installation Windows

Le même EXE contient les traductions française et anglaise de l’assistant. Il s’ouvre en français si la langue d’affichage de la session Windows est le français. L’anglais couvre les autres langues. Le script `package.py` fournit à `jpackage` le fragment WiX, les deux traductions et les illustrations. Il compile le détecteur de langue avec le compilateur Visual Studio C++ x64 et le SDK Windows, qu’il recherche automatiquement pour la construction du paquet.

`--license-file` charge l’extension d’interface WiX dans `jpackage`. L’assistant Slimdeo utilise ses dialogues système pour les erreurs et fichiers déjà ouverts. Il conserve la licence dans les fichiers installés et passe directement de l’accueil à la confirmation d’installation.

Depuis la racine du dépôt, lancer `PYTHONPATH=packaging python3 -m unittest windows.test_resources` pour vérifier la génération des deux langues et les ressources du fragment. La compilation et le contrôle de cohérence MSI s’exécutent sous Windows avec WiX.

Sur un bureau Windows interactif sans Slimdeo installé, le script suivant ouvre l’EXE exact, vérifie les libellés de l’accueil et choisit **Annuler**. Il vérifie ensuite la fermeture du paquet, l’empreinte de l’EXE et l’absence d’installation. L’option `-Screenshot` vérifie les couleurs de l’illustration et écrit la capture dans un nouveau PNG. Elle demande directement le rendu de la fenêtre à Windows. Si le rendu ne contient pas l’illustration attendue, elle essaie de capturer la fenêtre depuis l’écran.

```powershell
powershell.exe -NoProfile -File packaging/windows/qualify_ui.ps1 -Installer C:\recette\Slimdeo-0.1.1.exe -Screenshot C:\recette\accueil-slimdeo.png
```

Le test suit la langue Windows par défaut. Il accepte aussi `-Language fr` ou `-Language en` pour ouvrir l’assistant dans l’autre langue et vérifier la traduction du même EXE.

Cette exécution s’ajoute à la recette silencieuse. Le parcours **Installer** puis **Ouvrir Slimdeo**, la navigation au clavier et un téléchargement soumis à SmartScreen se vérifient séparément sur un poste Windows 11 de recette.

[Ressources de jpackage](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jpackage.html#jpackage-resource-directory) · [Validation des dialogues MSI](https://learn.microsoft.com/windows/win32/msi/ice20) · [Langue d’affichage Windows](https://learn.microsoft.com/windows/win32/api/winnls/nf-winnls-getuserdefaultuilanguage)
