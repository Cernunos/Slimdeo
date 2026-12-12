# Distribution Windows avec une identité vérifiée

Le choix du canal détermine comment Windows établit la confiance avant le premier lancement. L’empreinte SHA-256 permet de comparer deux fichiers. L’identité de l’éditeur vient d’une signature de code approuvée par Windows et la réputation SmartScreen peut évoluer séparément. [Réputation SmartScreen](https://learn.microsoft.com/fr-fr/windows/apps/package-and-deploy/smartscreen-reputation)

| Canal | Installation et confiance | Dépendance de publication |
| --- | --- | --- |
| **MSIX depuis le Microsoft Store** | Le Store signe et héberge le paquet certifié. Windows gère l’installation et la mise à jour. Ce canal évite l’avertissement de téléchargement SmartScreen. | Compte développeur vérifié, identité du paquet réservée dans Partner Center et certification du produit. Le parcours d’inscription particulier est gratuit. |
| **EXE autonome depuis GitHub** | Authenticode identifie le signataire. Un nouvel installateur signé peut déclencher un avertissement de réputation. | Certificat de signature de code reconnu par Windows, signature horodatée et qualification du fichier signé. |
| **EXE ou MSI référencé sur le Store** | Le Store distribue un lien vers l’installateur hébergé par l’éditeur. | L’éditeur fournit le fichier signé et un lien HTTPS stable. La signature gratuite du Store s’applique aux paquets MSIX et AppX. |

[Choisir un canal Windows](https://learn.microsoft.com/en-us/windows/apps/package-and-deploy/choose-distribution-path) · [Signature des paquets soumis](https://learn.microsoft.com/en-us/windows/apps/publish/get-started#frequently-asked-questions)

Pour un EXE distribué hors Store, Azure Artifact Signing Public Trust accepte les organisations de l’Union européenne. Pour un compte individuel, Microsoft limite actuellement l’accès aux États-Unis et au Canada. SignPath Foundation peut fournir un certificat à un projet libre qui remplit ses critères et est accepté. Le certificat désigne la fondation comme éditeur et chaque publication signée demande une approbation. Une autre voie utilise une autorité de certification qui accepte l’identité du mainteneur et propose une signature de code reconnue par Windows. [Conditions Public Trust](https://learn.microsoft.com/en-us/azure/artifact-signing/quickstart#prerequisites) · [Conditions SignPath Foundation](https://signpath.org/terms)

## Première publication sur le Microsoft Store

Slimdeo est réservé sous l’identité `Cernunos.Slimdeo`. La première soumission concerne le MSIX Windows 11 x64, version Store `1.0.0.0`, construit depuis `edccc97442ba0d6260489101916b3b7bbf455735`. Le parcours CI a installé et désinstallé une copie du paquet signée pour le test sur Windows 11 Arm en émulation x64. Il a converti une vidéo avec les outils embarqués et contrôlé la taille, le VMAF intégral et l’empreinte de l’original. [Construction et recette du MSIX soumis](https://github.com/Cernunos/Slimdeo/actions/runs/48964038719)

Le 12 décembre 2026, Partner Center indiquait que la soumission était en prétraitement avec publication automatique après certification. Les liens GitHub de la fiche ont été ouverts sans authentification. La fiche Store renvoyait vers un produit indisponible.

Quand Microsoft publie Slimdeo, ouvrir `https://apps.microsoft.com/detail/9NVKMW8DTQ3N` sans session Partner Center et vérifier le nom **Slimdeo**, l’éditeur **Cernunos** et la disponibilité dans les marchés choisis. Sur un PC Windows 11 x64 avec un compte standard, suivre le parcours client depuis la fiche, cliquer sur **Installer**, puis ouvrir Slimdeo depuis **Démarrer**. Effectuer la [recette avant distribution](qualification.md#recette-avant-distribution) avec le dossier d’état du compte. Prévoir un essai séparé de reprise depuis l’EXE bêta avant d’annoncer la migration de ses données.

Après ce contrôle, remplacer le statut de certification dans les deux sections d’installation du README par **Installer depuis le Microsoft Store** et le lien public vérifié. Donner la même destination Windows dans les notes de la release GitHub. La bêta EXE reste accessible depuis son propre tag. [Lien vers la fiche Store](https://learn.microsoft.com/en-us/windows/apps/publish/view-app-identity-details#link-to-your-apps-listing)

## Construire le MSIX de Slimdeo

Le script `packaging/store/build.py` place l’image d’application Windows x64 dans un MSIX. Il exige le lanceur, le runtime Java et les deux outils vidéo privés. Il utilise le manifeste de bureau de Windows et lance la validation `MakeAppx` du SDK. Il contrôle ensuite l’intégrité du manifeste, des logos et des binaires essentiels dans l’archive. [Documentation MakeAppx](https://learn.microsoft.com/en-us/windows/msix/package/create-app-package-with-makeappx-tool) · [Applications MSIX à confiance totale](https://learn.microsoft.com/en-us/windows/msix/msix-container)

### Paquet avec identité de recette

```powershell
python packaging/store/build.py `
  --app-image target/beta-build/images/Slimdeo `
  --name Cernunos.Slimdeo.Test `
  --publisher 'CN=Slimdeo Packaging Test' `
  --publisher-display-name 'Slimdeo Packaging Test' `
  --version 1.0.0.0 `
  --output target/store-validation/Slimdeo-test.msix
```

Cette identité sert à vérifier la construction et le contenu du paquet. Le contrôle CI MakeAppx porte sur le fichier de soumission et sa structure. La recette d’installation publique s’effectue sur la version certifiée et signée par le Store. [Exigences des soumissions MSIX](https://learn.microsoft.com/en-us/windows/apps/publish/publish-your-app/msix/app-package-requirements)

La recette Windows 11 installe une copie de test signée avec un certificat éphémère, active le paquet et contrôle la conversion avec ses outils embarqués. Elle retire ensuite le paquet et le certificat du runner. Le rapport seul est conservé après le test du paquet signé. Ce circuit sert à vérifier l’installation et le fonctionnement avant soumission.

### Soumission au Store

1. Utiliser le [parcours développeur Microsoft Store](https://storedeveloper.microsoft.com/) pour valider l’identité du titulaire et réserver le produit. Microsoft demande une pièce d’identité officielle et un selfie au particulier. Récupérer `Package/Identity/Name`, `Package/Identity/Publisher` et le nom affiché de l’éditeur depuis Partner Center. [Inscription individuelle](https://learn.microsoft.com/en-us/windows/apps/publish/whats-new-individual-developer)
2. Construire depuis l’image qualifiée en utilisant ces trois valeurs et une version propre au Store. Le numéro a quatre éléments, commence par une valeur positive et se termine par `0` avant traitement par le Store. [Version et identité du paquet](https://learn.microsoft.com/en-us/windows/apps/publish/publish-your-app/msix/app-package-requirements#package-version-numbering)
3. Préparer la fiche du produit, l’[URL publique de confidentialité](https://github.com/Cernunos/Slimdeo/blob/main/docs/confidentialite.md), les conditions AGPL de Slimdeo et l’accès aux sources correspondantes des composants distribués. Renseigner les conditions de licence du produit pour que la fiche reprenne la licence du projet. Dans les notes de certification, décrire l’usage de `runFullTrust` par le lanceur JavaFX de bureau et ses processus vidéo locaux. Fournir une courte recette avec un média autorisé. Sélectionner la disponibilité et le moment de publication avant la soumission. [Contrat développeur Microsoft Store](https://learn.microsoft.com/en-us/legal/windows/agreements/app-developer-agreement#page=12) · [Liste de contrôle Microsoft Store](https://learn.microsoft.com/en-us/windows/apps/publish/store-readiness-checklist) · [Notes de certification](https://learn.microsoft.com/en-us/windows/apps/publish/publish-your-app/msix/manage-submission-options)
4. Soumettre le MSIX à la certification. Une fois signé par le Store, qualifier l’installation depuis la fiche avec un compte standard et les politiques Windows habituelles. Tester Windows 11 x64, un premier lancement sans outils externes, la conversion hors ligne, l’intégrité des originaux, la mise à jour et la désinstallation. Qualifier la reprise des données d’une version EXE séparément. [Migration de la version Web vers la version Store](https://learn.microsoft.com/en-us/windows/apps/distribute-through-store/how-to-transition-users-from-your-web-unpackaged-app-to-store-packaged-app)

## Contrôle du canal EXE

Pour une publication directe signée, faire la qualification finale après signature et horodatage. Vérifier la chaîne, l’horodatage et l’identité attendue de l’éditeur, puis calculer et consigner le SHA-256 du fichier signé. Une vérification Windows avec `signtool verify /pa /all /tw /v chemin-vers-Slimdeo.exe` doit retourner `0`. Qualifier ensuite le téléchargement et le lancement de ce même fichier sous Windows 11 x64 depuis le canal de publication, avec SmartScreen actif. Un EXE de CI non signé reste un candidat de recette. [Vérifier une signature avec SignTool](https://learn.microsoft.com/en-us/windows/win32/seccrypto/using-signtool-to-verify-a-file-signature) · [Options SignTool](https://learn.microsoft.com/en-us/windows/win32/seccrypto/signtool)
