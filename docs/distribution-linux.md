# Installer Slimdeo sur Ubuntu

Slimdeo est proposé en bêta pour **Ubuntu 24.04 LTS sur un PC Intel ou AMD 64 bits**. Le paquet inclut Java, FFmpeg et ffprobe.

1. [Télécharge le paquet Slimdeo pour Ubuntu](https://github.com/Cernunos/Slimdeo/releases/download/v0.1.6-beta.1/slimdeo_0.1.6_amd64.deb).
2. Dans **Téléchargements**, ouvre le fichier avec le **Centre d’applications**. Si le double-clic ouvre une autre application, fais un clic droit et choisis **Ouvrir avec… → Centre d’applications**.
3. Clique sur **Installer**, puis ouvre **Slimdeo** depuis le menu des applications.

Le Centre d’applications d’Ubuntu 24.04 à jour sait installer des paquets locaux téléchargés. Si cette option est indisponible sur ton PC, ouvre un terminal dans le dossier du fichier et exécute la commande ci-dessous. [Documentation Ubuntu](https://ubuntu.com/desktop/docs/en/24.04/explanation/snap-and-deb-packages/)

```bash
sudo apt install ./slimdeo_0.1.6_amd64.deb
```

Pour vérifier le fichier, calcule `sha256sum slimdeo_0.1.6_amd64.deb` et compare le résultat à la ligne du même nom dans `SHA256SUMS`. Le paquet GitHub est fourni sans signature intégrée. La bêta publique précède l’option de maintien éveillé. [Bêta 0.1.6 et empreintes](https://github.com/Cernunos/Slimdeo/releases/tag/v0.1.6-beta.1)

### Mettre à jour ou désinstaller

Pour mettre à jour, télécharge une version plus récente dans les [versions GitHub](https://github.com/Cernunos/Slimdeo/releases) et ouvre le nouveau paquet de la même façon.

Pour effacer les données Slimdeo de ton compte, utilise **Journal des essais → Effacer les données locales…** dans cette bêta. Les versions avec l’historique des lots proposent **Aide → Effacer toutes les données locales…**. Ferme l’application, puis utilise cette commande pour retirer le paquet, ses fichiers et son raccourci. Tes vidéos et tes CSV exportés sont conservés. [Détails de la recette de suppression](qualification.md#suppression-du-programme-et-des-données)

```bash
sudo apt purge slimdeo
```

## English

The beta package supports **Ubuntu 24.04 LTS on 64-bit Intel and AMD PCs**. Java, FFmpeg and ffprobe are included.

1. [Download the Slimdeo package for Ubuntu](https://github.com/Cernunos/Slimdeo/releases/download/v0.1.6-beta.1/slimdeo_0.1.6_amd64.deb).
2. In **Downloads**, open the file with **App Center**. If double-clicking opens another application, right-click the file and choose **Open With… → App Center**.
3. Click **Install**, then open **Slimdeo** from the app menu.

If App Center cannot open the file, open a terminal in the download folder and run `sudo apt install ./slimdeo_0.1.6_amd64.deb`. For updates, download a newer package from [GitHub Releases](https://github.com/Cernunos/Slimdeo/releases) and install it the same way.

To check the download, run `sha256sum slimdeo_0.1.6_amd64.deb` and compare the result with the matching line in `SHA256SUMS`. The package has no embedded signature. The public beta predates the keep-awake option. [GitHub beta and checksums](https://github.com/Cernunos/Slimdeo/releases/tag/v0.1.6-beta.1)

To clear Slimdeo's saved data for your account, use **Attempt journal → Clear local data…** in this beta. Versions with batch history offer **Help → Clear all local data…**. Close Slimdeo and run `sudo apt purge slimdeo` to remove the package and its shortcut. Your videos and exported CSVs are kept.

## Qualification et prochain canal Ubuntu

Le fichier bêta publié a été téléchargé sans compte et contrôlé avec les SHA-256 de la release. Sa [recette CI](https://github.com/Cernunos/Slimdeo/actions/runs/48870854731) couvre l’installation et la purge par APT, la mise à niveau depuis la version 0.1.0, l’ouverture d’une fenêtre et les conversions avec les outils intégrés. La recette de la 0.1.7 prend désormais la bêta publique comme version de départ. Le parcours **Fichiers → Centre d’applications → Installer** et la veille réelle restent à observer sur Ubuntu Desktop avec le paquet retenu pour la distribution. [Matrice des paquets](qualification-distribution.md) · [Recette sur poste](recette-veille-poste.md)

Le prochain canal à qualifier sur Ubuntu est le **Snap Store** avec confinement strict, pour proposer la recherche, l’installation et les mises à jour depuis le Centre d’applications. Le pilote doit vérifier l’accès aux vidéos et aux dossiers de sortie, la reprise des lots, la conversion hors ligne, l’ouverture des fichiers, la prise en charge des supports externes et la suppression des données. Tester notamment une source sur USB et une destination ext4, puis le refus propre d’une destination sans liens physiques. Qualifier la purge sans nouvelle sauvegarde d’état. [Centre d’applications](https://ubuntu.com/desktop/docs/en/24.04/how-to/software/install-an-application/) · [Accès aux supports externes](https://snapcraft.io/docs/reference/interfaces/removable-media-interface/)

Pour les autres distributions, évaluer Flatpak et Flathub après le pilote Ubuntu, en mesurant le parcours sur un système qui intègre déjà Flatpak et en vérifiant les droits sur les médias et les sorties. [Installation de Flatpak sur Ubuntu](https://flatpak.org/setup/Ubuntu)
