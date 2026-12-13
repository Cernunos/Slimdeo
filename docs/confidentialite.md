# Confidentialité de Slimdeo / Slimdeo privacy

## Français

Slimdeo est une application de bureau libre de compression vidéo. La lecture des vidéos, leur conversion et les mesures de qualité s’effectuent sur ton ordinateur. Toutes ces fonctions sont disponibles hors ligne.

La recherche facultative par contenu lit un échantillon de 4 Mio au maximum dans chaque fichier candidat. Slimdeo le place dans un fichier temporaire local le temps du sondage, puis le retire. Un arrêt brutal du programme peut laisser ce fichier dans le dossier temporaire du système.

Slimdeo enregistre localement le lot en cours, les rapports archivés et le journal technique des essais. Le lot et ses rapports contiennent les chemins des fichiers que tu as sélectionnés, leurs empreintes, les réglages et les résultats. Le journal contient des caractéristiques techniques et les mesures de conversion. Tu choisis si tu veux en exporter une copie CSV. L’export exclut les chemins et les empreintes des fichiers.

Slimdeo enregistre sur ton ordinateur tes choix de langue et de maintien de l’ordinateur éveillé. **Aide → Effacer toutes les données locales…** efface aussi ces préférences.

Lorsque tu enregistres une collection, Slimdeo conserve son nom, les chemins des dossiers dans leur ordre et les options de découverte dans le répertoire d’état local. Tu peux retirer la définition depuis **Collections…** ou les effacer toutes depuis **Aide → Effacer toutes les données locales…**. Les dossiers et leurs médias restent à leur emplacement.

Pendant une conversion, un registre privé garde le chemin du dossier de travail et l’identifiant du processus qui l’utilise. Il sert à reconnaître les fichiers temporaires abandonnés après un arrêt brutal.

Dans l’historique, tu peux retirer un rapport précis. Le menu **Journal des essais** permet d’effacer le journal technique et le menu **Aide** permet d’effacer toutes les données locales. Les vidéos d’origine, les vidéos produites et les copies CSV que tu as exportées sont des fichiers séparés, que tu gères depuis ton système.

Les demandes concernant Slimdeo peuvent être adressées au mainteneur depuis le [dépôt du projet](https://github.com/Cernunos/Slimdeo).

## English

Slimdeo is a free and open-source desktop application for video compression. Video decoding, conversion and quality measurements take place on your computer. These features are available offline.

The optional content search reads a sample of up to 4 MiB from each candidate file. Slimdeo puts it in a local temporary file while the probe runs, then removes it. Terminating the application abruptly can leave that file in the operating system’s temporary folder.

Slimdeo stores the current batch, archived reports and the attempt journal on your computer. Batches and their reports include the paths and fingerprints of the files you select, settings and results. The journal includes technical media properties and conversion measurements. You can choose to export a CSV copy of it. The export excludes file paths and fingerprints.

Slimdeo stores your language and keep-awake preferences on your computer. **Help → Clear all local data…** also clears these preferences.

When you save a collection, Slimdeo keeps its name, ordered folder paths and discovery settings in its local state directory. Use **Collections…** to remove a definition or **Help → Clear all local data…** to remove all of them. The folders and their media stay where they are.

During a conversion, a private registry keeps the staging directory path and the identity of the process using it. Slimdeo uses it to recognize staging files left after an abrupt stop.

You can remove an individual report from the history. **Attempt journal** offers a restricted action for the technical journal and **Help** offers an action to clear all local data. Original videos, converted videos and CSV copies you exported are separate files that you manage in your operating system.

Questions about Slimdeo can be directed to its maintainer through the [project repository](https://github.com/Cernunos/Slimdeo).
