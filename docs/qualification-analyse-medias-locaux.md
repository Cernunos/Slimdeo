# Analyse de lot et pistes supplémentaires

## Retour sur le candidat autonome

Sur 29 lignes, quatre ont atteint 95 points VMAF sur les extraits et 25 ont été indiquées comme sources incompatibles. Le total de taille MKV estimée couvrait une ligne. Le score sur extraits, l’éligibilité à une estimation de taille et le résultat d’une conversion intégrale correspondent à trois décisions distinctes. La source citée à 96,121121 points sur extraits mesurait 5,13 Mio. Son inspection a duré 0,814 s et la recherche 3,774 s. Les vidéos dépassant 1 Go étaient signalées comme longues à analyser, sans relevé de durée pour ces lignes. Des fichiers visibles avec du contenu conservé à distance ont été téléchargés pendant l’analyse. Ces observations concernent le candidat autonome de la PR #41, dont l’EXE a pour SHA-256 `329547b8d10a291628b8fac2f9a15b2467307351280a267a676cee6be8311745`. [PR du candidat](https://github.com/Cernunos/Slimdeo/pull/41)

## Refus et informations de piste

Le suffixe du fichier indique un conteneur. Dans un MOV ou un MP4, la présence d’une piste supplémentaire déclenche un contrôle de son profil de conservation. Le refus indique désormais le type, le codec et le tag connus de la piste dans le détail du résultat d’analyse ou de conversion. Le détail reste consultable après réouverture d’un rapport. Les anciens rapports gardent le motif générique si ces données sont absentes. Quand **Chercher par contenu** bloque déjà une ligne à la découverte, **Inspecter une vidéo…** affiche les pistes du fichier local.

| Source synthétique | Pistes | Résultat avec FFmpeg 8.1.4 du DEB de la PR #40 |
| --- | --- | --- |
| MP4 de référence | H.264 seul | 262 140 → 51 376 octets et 97,720983 points VMAF intégral |
| MP4 avec timecode qualifié | H.264 et `tmcd` | 262 593 → 52 823 octets et 97,720983 points VMAF intégral |
| MOV sous-titré | H.264 et `subtitle` / `mov_text` / `text` | Refus de la piste supplémentaire |
| MP4 de contrôle | H.264 et `data` / `bin_data` / `gpmd` | Refus de la piste supplémentaire |

La fixture `gpmd` est un timecode dont le tag a été modifié, ce qui exerce le refus d’une piste de données non qualifiée. Une vraie piste de télémétrie demande son propre corpus. Le relevé du lot réel est nécessaire pour mesurer la part des différents profils parmi les 25 lignes écartées. La matrice des profils publiables conserve son périmètre et le contrôle de pistes reste obligatoire.

## Lectures de l’analyse indicative

L’analyse utilise l’identité et les attributs du fichier au début et à la fin de la lecture. Elle ne calcule plus les deux empreintes SHA-256 intégrales utilisées auparavant dans ce parcours. L’inspection FFmpeg et la recherche sur extraits restent nécessaires à l’estimation actuelle. Une réécriture en place qui conserve aussi l’identité, la taille et les dates peut échapper au contrôle indicatif. La conversion et la publication conservent leurs contrôles d’empreinte et de revalidation, de taille strictement réduite, de pistes et de VMAF intégral.

Le banc utilise un MP4 H.264 de deux secondes, puis le même profil avec la piste `gpmd` refusée. Une boîte MP4 `free` de 1 150 Mio porte chaque fichier à 1,206 Go logiques sur ext4. Elle isole l’effet d’une lecture séquentielle des octets de celui du décodage. Chaque mesure suit une analyse de chauffe dans la même JVM. Java Flight Recorder compte les octets lus par la JVM sur le chemin source. Ce compteur exclut les lectures des sous-processus FFmpeg et ffprobe. Les temps sont ceux de la ligne entière dans le banc local avec Java 25.

| Profil | Avant, octets Java par ligne | Correctif, octets Java par ligne | Avant, médiane et étendue (s) | Correctif, médiane et étendue (s) |
| --- | ---: | ---: | ---: | ---: |
| H.264, 1 206 124 540 octets logiques | 2 412 249 080 | 0 | 2,468 [2,205–2,632] | 0,370 [0,296–0,382] |
| H.264 avec `gpmd`, 1 206 124 993 octets logiques | 1 206 124 993 | 0 | 0,987 [0,937–0,993] | 0,030 [0,029–0,059] |

Les trois répétitions du fichier admissible ont donné le même CRF 38 et 97,720983 points sur extraits avant et après. Le fichier restait hors du profil d’estimation de taille de la recette. Dans un essai séparé avec un fichier 1080p de 180 s et 263 160 840 octets, la médiane de trois lectures d’en-tête était de 0,009 s, celle du SHA-256 de 0,178 s et celle de l’inspection de toutes les images de 9,474 s. Les délais du banc creux quantifient le coût des lectures supprimées et doivent être complétés par des vidéos de longue durée pour qualifier une analyse bornée.

La même source 1080p (`silence-r16-plan-long.mp4` de la [réserve du lot espace disque](qualification-espace-temporaire-videos-longues.md)) a aussi été analysée de bout en bout, avec un passage après chauffe par version. Le délai est passé de 17,170 à 15,954 s et les lectures Java de la source de 526 321 680 à zéro octet. L’inspection prend encore 10,071 s sur le correctif. Le CRF 38, le score de 97,772814 sur extraits et la plage de 4 104 539 à 6 419 922 octets restent identiques sur les deux passages.

### Rejouer le banc local

Dans un dossier de travail vide, utiliser les deux outils FFmpeg embarqués dans le paquet qualifié et Java 25. Préparer les données avec les commandes suivantes. Le support doit permettre les fichiers creux.

```bash
"$SLIMDEO_MEDIA/ffmpeg" -v error -nostdin -f lavfi -i 'testsrc2=size=320x180:rate=25' \
  -t 2 -c:v libx264 -preset ultrafast -crf 12 -pix_fmt yuv420p -colorspace bt709 \
  -color_range tv -movflags +faststart base.mp4
"$SLIMDEO_MEDIA/ffmpeg" -v error -nostdin -i base.mp4 -map 0:v:0 -c copy \
  -timecode 00:01:02:03 timecode.mp4
python3 - <<'PY'
from pathlib import Path
from struct import pack

base = Path('base.mp4').read_bytes()
with_track = Path('timecode.mp4').read_bytes().replace(b'tmcd', b'gpmd')
size = 1150 * 1024 * 1024
for name, content in [('grand-h264.mp4', base), ('grand-piste.mp4', with_track)]:
    with open(name, 'wb') as file:
        file.write(content)
        file.write(pack('>I4s', size, b'free'))
        file.seek(size - 9, 1)
        file.write(b'\0')
PY
```

Lancer le banc une fois pour chaque fichier et répétition avec le JAR installé par le DEB de la PR #40, puis avec `target/classes` du correctif compilé avec Maven. Utiliser le même dossier des outils et un nom d’enregistrement distinct par essai.

```bash
java -Dslimdeo.media.dir="$SLIMDEO_MEDIA" --class-path "$SLIMDEO_CLASSES" \
  "$SLIMDEO_REPO/tools/MeasureAnalysisReads.java" grand-h264.mp4 h264-1.jfr
```

## Fichiers à la demande

Sous Windows x64, un contrôle des attributs de fichier identifie les sources signalées comme indisponibles localement avant la lecture de leur contenu. Une source reportée peut être rendue disponible hors connexion, puis recherchée par **Actualiser l’aperçu**. Le contrôle utilise les attributs publiés par Windows. Les montages et fournisseurs qui exposent un fichier distant comme un fichier ordinaire peuvent encore déclencher une lecture réseau. Un changement de disponibilité pendant l’ouverture reste possible. L’utilisation de OneDrive avec un compte réel se vérifie séparément sur poste. [Attributs Win32](https://learn.microsoft.com/en-us/windows/win32/fileio/file-attribute-constants) · [Fichiers OneDrive à la demande](https://support.microsoft.com/fr-fr/onedrive/save-disk-space-with-onedrive-files-on-demand-for-windows)

Le test `WindowsCloudFilesTest` affecte l’attribut `Offline` à un fichier local temporaire avec `attrib +o`, exerce le chemin Win32 et vérifie que la découverte, l’inspection, l’analyse, la conversion et le contrôle de preuve écartent la lecture. Il retire le drapeau et vérifie que la ligne redevient prête. Des tests de masques distinguent le téléchargement nécessaire, le fichier cloud local et les autres fichiers. Le rapport sauvegardé expose le diagnostic sur les nouvelles versions et conserve un motif bloquant lisible par les versions précédentes.

## Inventaire de 10 240 fichiers

Le [banc des sorties vérifiées](qualification-sorties-verifiees.md#banc-de-10-240-fichiers) a été rejoué avant et après le correctif sur le même arbre local. Dans les deux cas, cinq ouvertures après chauffe ont déclenché chacune un parcours, 192 sondes et trois contrôles SHA-256 totalisant 46 167 octets. Les sept éditions qui suivent chaque ouverture ont réutilisé l’inventaire sans parcours, sonde ni empreinte. Les deux sorties vérifiées restent éligibles à l’exclusion puis à la réinclusion. Le scénario saturé garde 270 lignes avec 256 sondes et une seule empreinte. Ces résultats portent sur le corpus Linux local.

| Phase | Avant, médiane et étendue (ms) | Correctif, médiane et étendue (ms) |
| --- | ---: | ---: |
| Ouverture après chauffe | 1 330,779 [1 306,311–1 403,991] | 1 319,741 [1 214,269–1 358,792] |
| Éditions stables | 6,357 [3,567–14,104] | 6,204 [4,100–9,746] |
| Annulation du parcours | 2,883 [1,253–3,931] | 1,216 [0,870–2,335] |

Le suivi JFR des trois lectures à l’ouverture repère désormais le chemin d’empreinte ciblée `LocalBatchFiles.sourceFingerprint`, commun aux deux versions. Les mesures d’annulation couvrent trois interruptions d’une sonde active par version.

## Clavier et accessibilité

Sous Xvfb et JavaFX 25.0.2, la fenêtre a été exercée au clavier à 760 × 660 dans les douze catalogues. La recette ouvre une collection, lance l’analyse via **Ctrl+Maj+A**, sélectionne les deux pistes de refus synthétiques et copie le détail accessible au clavier. **F6** rend le focus au tableau et conserve la sélection. Le fichier à télécharger se distingue des médias incompatibles dans le bilan et dans l’aperçu après activation de la recherche par contenu. Ce statut est injecté dans le test applicatif. Les chemins de détection Win32 sont exercés séparément. Les empreintes des fichiers synthétiques restent stables.
