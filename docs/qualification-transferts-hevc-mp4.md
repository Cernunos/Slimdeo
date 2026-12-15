# MP4 HEVC à transferts SDR discordants

## Décision de rendu

Le parcours **Rendu d’origine** refuse les MP4 HEVC `hvc1` à une piste `mett` pour lesquels la boîte `nclx` et la configuration HEVC déclarent explicitement deux transferts différents parmi BT.709 et sRGB. Cette preuve isole le transfert sur un signal aux primaires et à la matrice BT.709, avec la même plage des deux côtés. Le diagnostic d’inspection et de bilan indique les deux déclarations. Il explique que la luminosité peut varier selon le lecteur et invite à conserver l’original.

| Option | Effet observé sur le rendu | Suite retenue |
| --- | --- | --- |
| Déclarer BT.709 dans le MKV et l’AV1 | Suit la référence indiquée par le conteneur MP4. Dans la chaîne FFmpeg mesurée, l’original apparaît selon sRGB et une sortie BT.709 change sa présentation. | Candidat si le produit propose une référence de rendu explicitement choisie. |
| Déclarer sRGB dans le MKV et l’AV1 | Suit la VUI HEVC. La chaîne GStreamer mesurée affiche l’original selon BT.709 et une sortie sRGB change sa présentation. | Même condition de choix et de preuve. |
| Archiver les déclarations, ou reproduire le conflit dans deux couches | Les déclarations sont conservables comme données descriptives. Le mapping vidéo de Matroska recommande de reporter au niveau conteneur les métadonnées codées qui s’appliquent au segment. Aucune équivalence de lecture n’est établie sur les deux chaînes mesurées. | Conserver ce cas dans la qualification d’un éventuel traitement explicite. |
| Transformer les pixels pour un rendu déterminé | Exige une référence choisie, des chaînes colorimétriques qualifiées et des contrôles de rendu, d’audio et de chronologie sur cette référence. | Sujet distinct si le volume de fichiers le justifie. |
| Refuser avant la recherche de CRF | Conserve le fichier et les deux déclarations. Donne la cause et les valeurs observées dans le bilan. | Décision du parcours Rendu d’origine. |

Sur des plans YUV identiques, les chaînes GStreamer et FFmpeg avec gestion des transferts produisent des tampons sRGB différents. Sur l’original, basculer le transfert mesuré dans FFmpeg produit jusqu’à 12,80 niveaux RGB sur 255 d’écart. Dans GStreamer, le 95ᵉ percentile des écarts atteint 16 sur 255 pour les trois premières images. Un contrôle VMAF sur six images attribue le même score au témoin et à un jumeau dont un octet de `nclx` a été changé. [Protocole reproductible et mesures](mesures-rendu-transferts-hevc.md)

## Détection et restitution

L’adaptateur `Mp4HevcTransferInspector` réutilise la lecture de `colr/nclx` employée par la preuve du portrait MP4. Il lit séparément la VUI de l’unique SPS dans la configuration HEVC avec le filtre natif `trace_headers`. Ce sondage est borné en temps, en taille de rapport et en nombre de paquets sondés. Il ne demande aucun encodage ni décodage intégral. Une déclaration absente, une configuration ambiguë ou une lecture indisponible laisse les contrôles de profil et de preuve existants produire le verdict. La vérification de la plage, du rendu, des pistes et de la taille passe toujours par les preuves prévues pour le profil. [Politique de publication](../src/main/java/cernunos/slimdeo/domain/quality/PublicationPolicy.java)

L’inspecteur individuel et le précontrôle de conversion utilisent cet adaptateur. L’inspecteur affiche séparément le transfert du conteneur et celui du flux. Le bilan enregistre le motif `UNSUPPORTED_SOURCE_MP4_TRANSFER_CONFLICT`. Le rapport de lot liste ce motif et deux valeurs normalisées. Un lot avec ce motif reste lisible par la version de la PR #58, qui affiche son motif générique de couleur. [Rapport anonymisé](qualification-diagnostic-lot.md)

## Témoins et preuves séparées

| Source | Déclarations | Chronologie `mett` | Résultat dans le candidat |
| --- | --- | --- | --- |
| Pixel 10 Pro XL, ralenti 1080p, 73,69 s, 77 025 702 octets | `nclx` 1 et VUI 13, plage limitée | 2 212 paquets pour 2 212 images, chaque triplet PTS/DTS/durée identique | Refus typé avant recherche de CRF |
| Pixel 10 Pro XL, 1080p à environ 60 i/s, 31,08 s, source indépendante | Même conflit | 1 863 triplets identiques sur 1 863 | Même refus |
| Pixel 10 Pro XL, 1080p à environ 60 i/s, 10,02 s, source indépendante | Même conflit | 597 paquets pour 599 images, liste d’édition `mett`, départ sélectif à 33,5 ms | Même refus colorimétrique. Le désalignement est une seconde observation expérimentale. |

Le DEB exact de la PR #58 reproduit un rejet de déclaration couleur pour le premier témoin. Sur le candidat, les trois originaux sont intacts et aucun MKV n’est généré. La cible de la tentative est 95. Faute de candidat, la taille et le VMAF intégraux sont indisponibles. L’essai des transferts utilise trois courts appels au binaire exact du DEB #58, avec une médiane de 15 ms par appel sur le témoin. Le fichier du témoin appartient à la vidéothèque privée. Les deux originaux indépendants viennent d’une comparaison publique dont les métadonnées indiquent le même appareil. [Source publique indépendante](https://rutube.ru/video/3f5e1d0793c1874964d26da98f9cd987/)

Sur le ralenti, la piste AAC LC stéréo à 48 kHz commence à 485 ticks audio, soit 10,104 ms après la vidéo. Sa liste d’édition contient une entrée vide de 101 ticks sur l’horloge film à 10 kHz et une entrée média à partir de zéro. Les 3 406 paquets AAC incluent des intervalles irréguliers. Les 2 212 paquets `mett` alignés totalisent 483 824 octets.

Un remux expérimental HEVC et AAC en MKV avec les outils de la PR #58 conserve les 3 406 charges AAC, les 3 487 744 échantillons par canal et leur empreinte PCM. L’horloge MKV à 1 ms place le premier audio à 10 ms et change les instants relatifs des paquets et images audio de 0,48 ms au maximum. Trois durées de paquet AAC changent dans le rapport natif, avec les intervalles réels préservés à la précision de l’horloge. La fin de l’audio décodé passe de 72 682,458 à 72 682,333 ms, environ une seconde avant la fin vidéo dans les deux cas. La preuve de copie AAC `PIXEL_CAMERA` accepte ce remux et refuse un remux témoin qui ajoute volontairement 5 ms à l’audio. Le protocole de remux ne constitue aucune qualification du rendu AV1 ou de l’archivage des pistes sur ces sources.

## Régressions

Les mires isolent les deux sens du conflit entre transferts, la plage seule, le signal cohérent en pleine plage et en plage limitée, l’absence de déclaration `nclx`, le décalage initial AAC de 10 ms et une piste `mett` incomplète. Les profils déjà qualifiés exercent encore séparément la publication d’un portrait plein format, la preuve de copie audio, les paquets `mett` et leur archive. [Tests du profil](../src/test/java/cernunos/slimdeo/infrastructure/ffmpeg/PixelSlowMotionIntegrationTest.java) · [Recette Pixel](qualification-pixel-mett.md)
