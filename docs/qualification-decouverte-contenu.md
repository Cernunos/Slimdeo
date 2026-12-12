# Retrouver les vidéos mal nommées

**Ajouter un dossier…** utilise les extensions de vidéo courantes. Cette recherche rapide fait apparaître les fichiers `.mp4`, `.mov`, `.mkv`, `.webm`, `.avi`, `.asf` et `.wmv`. **Inclure les sous-dossiers** donne le même périmètre aux deux modes. Active **Chercher par contenu** pour retrouver aussi une vidéo renommée ou sans extension. Pour sélectionner directement un fichier dont le nom est atypique, utilise **Tous les fichiers** dans le sélecteur.

| État dans l’aperçu | Ce qu’il indique |
| --- | --- |
| **Vidéo reconnue** | Le sondage a identifié une piste vidéo à partir du contenu. Slimdeo vérifie la source et la sortie intégrales avant toute publication. |
| **Profil non qualifié** | Une piste vidéo a été identifiée. Le sondage a relevé une caractéristique hors du périmètre, par exemple un codec d’archive différent, du 4:4:4, du HDR PQ, des sous-titres ou des chapitres. |
| **Fichier illisible** | Le média attendu est inaccessible, son en-tête ne correspond pas au périmètre ou les octets lus en entier ne donnent pas un rapport exploitable. |
| **Vidéo non vérifiée** | Le sondage est non concluant, par exemple si les données nécessaires se trouvent après la limite de lecture. Pour essayer une conversion d’un fichier que tu connais, désactive la recherche par contenu et ajoute ce fichier directement. Les contrôles complets s’appliquent au lancement. |
| **Aucune vidéo** | Aucun flux vidéo animé éligible au sondage n’a été observé. Une pochette audio ou une vignette ne compte pas comme vidéo. |
| **Fichier non examiné** | Un fichier ajouté explicitement ou reconnu par son extension reste visible quand le budget est atteint ou que l’outil est indisponible. Le contrôle complet intervient au lancement. |

**Résultats partiels** indique que le budget de recherche par contenu a été atteint. Les observations déjà obtenues restent visibles, et le parcours continue avec le filtre par extension. **Arrêter le parcours** interrompt le travail en cours. Les derniers compteurs donnent l’avancement atteint et **Actualiser l’aperçu** relance le scan. Un aperçu annulé ne peut pas être approuvé.

## Limites de lecture et conservation

- La traversée réutilise les exclusions du parcours récursif pour les liens et jonctions, les dossiers de travail Slimdeo et le dossier de sortie distinct placé dans la source. Une branche inaccessible n’empêche pas de trouver les vidéos dans les autres branches lisibles.
- Le sondage ouvre un fichier régulier local en lecture seule après contrôle du chemin. Il examine d’abord jusqu’à 24 octets. AVI, ASF, Matroska/WebM et la famille MOV/MP4 peuvent donner lieu à un sondage natif. Un document, une playlist ou une séquence d’images ne déclenche pas de lecture d’autres médias.
- Le processus `ffprobe` reçoit sur son entrée standard un fichier temporaire dans lequel il peut se déplacer. Le protocole `fd` et une liste de démultiplexeurs encadrent la lecture. Le chemin de la source ne lui est pas transmis. Par fichier, l’échantillon est limité à 4 Mio, le rapport à 16 Kio et la sonde à 2 s. Le budget de 2 s couvre la copie et le processus, avec des vérifications entre opérations. Une opération bloquante du système de fichiers peut retarder le retour. Les paramètres de sonde demandent jusqu’à 64 paquets au relevé et un seul thread de décodage. Le moteur conserve au plus un échantillon et un processus natif de recherche en cours, y compris lorsqu’un nouvel aperçu remplace un scan annulé.
- L’aperçu peut lancer jusqu’à 256 sondes natives. Après 30 s consacrées au parcours approfondi, il ne lance plus de nouvelle sonde. Une sonde déjà engagée termine dans sa limite individuelle. Les fichiers admissibles au filtre rapide et les sélections explicites restent dans l’aperçu.
- Un MP4 dont l’index `moov` est compris dans l’échantillon peut être reconnu même si cet index se trouve après les données vidéo. Lorsque l’index se trouve après la partie lue, le MP4 peut rester **non vérifié** tout en étant valide. Le décodeur utilisé pour convertir conserve ses contrôles de contenu, de chemin et de durée sur la source intégrale.
- L’option, les compteurs et les reconnaissances restent dans le brouillon. Le plan approuvé conserve les chemins, les identités, les réglages, l’ordre et les motifs de blocage. Les lots des versions précédentes restent lisibles. Un lot contenant un nouveau motif de blocage doit être rouvert avec une version qui connaît ce motif.

## Premiers profils AVI et WMV

Ces profils progressifs à cadence constante utilisent un seul flux vidéo SDR 4:2:0 8 bits et au plus un flux audio. Le nom de la source peut être atypique. Les contrôles complets comparent les dimensions, le rapport d’aspect, les couleurs et la position de la chrominance, les horodatages par image, les pistes attendues et la synchronisation audio. Les sources sans plage explicite de ces profils utilisent l’interprétation SDR limitée. WMA 2 est qualifié en copie de piste. Pour ce flux, **Automatique** conserve le codec d’origine et les choix PCM/FLAC relèvent d’une recette distincte.

| Conteneur et vidéo d’entrée | Audio du profil | Source du test |
| --- | --- | --- |
| AVI · MPEG-4 Part 2 | Aucun ou PCM signé 16 bits little-endian | Mire synthétique à 320 × 180, 25 i/s, silencieuse ou avec audio PCM mono à 48 kHz |
| ASF · WMV2, souvent nommé `.wmv` | Aucun, PCM signé 16 bits little-endian ou WMA 2 en copie | Mire synthétique à 320 × 180, 25 i/s, silencieuse ou avec audio PCM ou WMA 2 mono à 48 kHz |

Le banc utilise des mires synthétiques déterministes et une tonalité sinusoïdale. La matrice s’applique aux combinaisons exercées. Les variantes entrelacées, les autres codecs AVI ou WMV et les chronologies irrégulières restent à qualifier. Les essais imposent un décodage intégral, un SHA-256 du signal audio décodé identique et une empreinte de la source inchangée. Un second lancement vers une sortie occupée vérifie son refus et l’intégrité de cette sortie.

Chaque conversion mesure les 50 images et applique une cible de 97. Les deux jeux d’outils sont les binaires de test épinglés et FFmpeg/ffprobe 8.1.4 extraits du `.deb`, lancés avec un `PATH` vide.

| Conversion en AV1/MKV | Source (octets) | Outils de test, VMAF intégral et octets de sortie | Outils du `.deb`, VMAF intégral et octets de sortie |
| --- | ---: | ---: | ---: |
| AVI MPEG-4 Part 2 sans audio | 367 554 | 97,580182 · 71 632 | 97,565465 · 64 777 |
| AVI MPEG-4 Part 2 + PCM | 566 038 | 97,580182 · 264 421 | 97,565465 · 257 566 |
| ASF WMV2 sans audio | 410 337 | 97,583647 · 71 236 | 97,739867 · 65 165 |
| ASF WMV2 + PCM | 669 671 | 97,583647 · 264 025 | 97,739867 · 257 954 |
| ASF WMV2 + WMA 2 | 468 107 | 97,583647 · 119 851 | 97,739867 · 113 780 |

## Reproduction du filtrage et recette

Sur `60b79bc`, la racine d’essai contenait deux dossiers et cinq vidéos vérifiées avec ffprobe. Le parcours de `LocalBatchFiles` n’a retourné que le MP4 au nom conventionnel. L’assertion qui attendait aussi le H.264 sans extension, le H.264 nommé `.dat`, l’AVI MPEG-4 Part 2 et le WMV2 échouait. Le moteur de la même révision refusait les deux nouveaux conteneurs à sa liste d’entrées autorisées.

1. Préparer cette racine et un dossier imbriqué avec un lien, un dossier de travail Slimdeo et le dossier de sortie. Lancer l’aperçu rapide puis l’aperçu avec **Chercher par contenu**. Ajouter un MP4 tronqué, un document ou une playlist portant une extension vidéo, une piste audio avec pochette et un ASF à codec WMV hors profil. Exercer des MP4 renommés en 4:4:4 ou HDR PQ, un MKV avec sous-titre et un MKV avec chapitres. Vérifier les lignes trouvées, leur état et les exclusions. La CI Windows exerce les contraintes de jonction du parcours de fichiers.
2. À 760 × 660, activer la recherche au clavier, lancer l’aperçu, sélectionner une ligne reconnue puis une ligne bloquée et lire leur détail. Exercer l’arrêt et le retour du focus. Répéter avec les libellés longs, puis vérifier les douze catalogues.
3. Qualifier les sorties à la cible 97. La sortie complète doit être plus petite et passer le VMAF intégral ainsi que les contrôles des caractéristiques. Vérifier les empreintes des fichiers protégés. Fermer puis reprendre un lot sauvegardé et constater que ses lignes, ses réglages et son ordre approuvés restent utilisables. Rejouer aussi les tests qui lisent les anciens schémas.

Lancer les commandes suivantes depuis un JDK 25 avec les binaires FFmpeg et ffprobe qualifiés dans le `PATH`. Pour utiliser le dossier des outils embarqués, ajouter `-Dslimdeo.media.dir=/chemin/absolu/vers/media` aux commandes.

```bash
./mvnw --batch-mode -Dmedia.integration=true -Dav1.integration=true verify
java -cp target/classes tools/MeasureContentDiscovery.java /chemin/vers/un/nouveau-dossier
```

Le programme de mesure crée son corpus local. Le dossier argument doit être neuf. La mesure commence à l’appel du planificateur et se termine au retour de l’aperçu. Elle comprend la traversée, les sondes éventuelles et la vérification des chemins. Elle exclut la génération du corpus, le rendu JavaFX et l’encodage.

## Mesures sur 10 240 fichiers

Le corpus synthétique est réparti en 64 sous-dossiers dans huit albums. Vingt-quatre sous-dossiers combinent des vidéos connues, deux noms atypiques, un AVI et un WMV ainsi que les cas ambigus ou illisibles. Les autres fichiers sont des documents et des images. Deux sous-arborescences de travail et de sortie sont exclues avant sondage. Les modes ont alterné sur le même arbre après un passage d’échauffement par mode. Le poste utilisait Debian 13.7 x86-64, un AMD EPYC 9V74, un système de fichiers ext4, Temurin 25.0.5.1+2-LTS et FFmpeg/ffprobe `n8.1.4-18-g22b33bc196-20261210`.

| Mode, cinq passages | Temps médian et étendue | Lignes retenues | Sondes natives |
| --- | --- | ---: | ---: |
| Rapide | 32,767 ms, de 30,757 à 39,002 ms | 192 | 0 |
| Par contenu | 2 671,099 ms, de 2 485,293 à 3 412,715 ms | 240, dont 144 reconnues et prêtes | 192 |

Le budget n’a pas été atteint sur cet arbre. La recherche a retrouvé 48 vidéos au-delà du filtre par extension. L’essai qui sature la limite de sondes vérifie à part le signalement de l’aperçu partiel et la présence d’un fichier à extension connue parmi les lignes prêtes. Pour tester l’annulation du corpus, interrompre après le passage des 1 024 fichiers avec une sonde encore active. Au dernier signal de progression, 1 080 fichiers avaient été examinés et 25 candidats trouvés. Sur trois essais, l’arrêt du planificateur a pris de 0,539 à 2,768 ms. La fin de la sonde a été observée entre 0,544 et 3,565 ms après l’interruption. Aucun aperçu à approuver n’a été retourné. Ces temps décrivent le corpus et le poste indiqués. Des médias plus nombreux, des lectures plus lentes ou un volume externe peuvent modifier le coût.
