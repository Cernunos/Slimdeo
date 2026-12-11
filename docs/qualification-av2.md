# Qualification expérimentale de l’AV2

La feuille de route de Slimdeo prévoit une sortie AV2 dans un fichier MKV, avec une piste audio PCM ou FLAC. La première étape vérifie la chaîne d’encodage et de mesure sur une mire synthétique. L’AOMedia Video Model (AVM) fournit l’encodeur `avmenc` et le décodeur `avmdec` de référence. [Spécification AV2 et logiciel de référence](https://av2.aomedia.org/)

## Comparaison reproductible

Lancer la recette avec les exécutables FFmpeg et ffprobe à qualifier ainsi que les deux exécutables de la même version d’AVM. Le FFmpeg utilisé doit inclure SVT-AV1 et libvmaf.

```bash
python3 packaging/qualify_av2.py \
  --ffmpeg /chemin/ffmpeg --ffprobe /chemin/ffprobe \
  --avmenc /chemin/avmenc --avmdec /chemin/avmdec
```

Le script produit dans un répertoire temporaire une mire de huit images SDR, en 192 × 108 pixels, 4:2:0 8 bits et 25 images par seconde. SVT-AV1 encode la référence Y4M à plusieurs CRF avec le preset 8. AVM l’encode à plusieurs QP avec `--cpu-used=9`. Le script décode les flux IVF avec leur chaîne respective, vérifie le format et le nombre d’images, puis mesure toute la mire avec VMAF v0.6.1. Pour les cibles 95, 97 et 99, le rapport JSON désigne le plus petit fichier testé qui atteint le seuil. Il consigne les versions des outils et l’empreinte SHA-256 de la référence, vérifiée après la recette.

Les tailles mesurées portent sur les fichiers IVF vidéo seuls. Il faut un corpus de vidéos réelles à plusieurs résolutions pour quantifier le gain sur un lot. Les durées dépendent des versions des encodeurs, des réglages et de la machine. [Filtre libvmaf de FFmpeg](https://ffmpeg.org/ffmpeg-filters.html#libvmaf)

## Résultats sur la mire

Essai sous Linux x64 avec le FFmpeg 8.1.4 du paquet Slimdeo 0.1.6 bêta et AVM 1.0.0 compilé pour la cible générique. Chaque candidat couvre les huit images. Le tableau retient le plus petit fichier testé par codec à chaque seuil. [Version de référence AVM](https://github.com/AOMediaCodec/avm/tree/v1.0.0)

| Cible VMAF | AV1 (CRF, VMAF, taille) | AV2 (QP, VMAF, taille) |
| ---: | --- | --- |
| 95 | 34 · 96,396388 · 5 494 octets | 156 · 96,202748 · 3 759 octets |
| 97 | 28 · 97,549333 · 7 066 octets | 100 · 98,904492 · 6 685 octets |
| 99 | 8 · 99,157274 · 13 997 octets | 80 · 99,162333 · 8 370 octets |

Au seuil de 99, les scores diffèrent de 0,005 point et le fichier IVF AV2 est environ 40 % plus petit sur cette mire. Les temps d’encodage pour cette cible sont de l’ordre du dixième de seconde avec SVT-AV1 et de la minute avec ce build générique d’AVM.

## Lecture et assemblage Matroska

Avec les binaires FFmpeg et ffprobe 8.1.4 de la bêta Ubuntu 0.1.6, un flux IVF produit par AVM 1.0.0 est identifié par le FourCC `AV02`. ffprobe rapporte `codec_name=unknown` et FFmpeg ne trouve aucun décodeur. Un essai de copie vers MKV renvoie un code de sortie nul tout en signalant que le codec est inconnu et qu’aucune image n’a été écrite. Une relecture de ce fichier échoue. La recette vérifie donc qu’un fichier obtenu est lisible et contient un flux AV2 décodable. Le rapport donne `readable_av2_video_track: false` pour ce build.

Le logiciel de référence peut écrire en WebM une piste vidéo `V_AV2`, que son propre décodeur sait lire. L’assemblage en MKV avec l’audio et la lecture dans un lecteur distinct constituent des contrôles supplémentaires. La liste publique des correspondances Matroska ne répertoriait pas `V_AV2` lors de la vérification du 11 décembre 2026. [Écriture WebM dans AVM](https://aomedia.googlesource.com/avm/+/fbd9d2ab82d296976bd564478bc38a20482c3ab6/common/webmenc.cc) · [Correspondances Matroska](https://www.matroska.org/technical/codec_specs.html)

## Conditions pour proposer l’AV2 dans Slimdeo

1. Qualifier les mêmes versions d’encodeur, de décodeur et de multiplexeur dans les paquets Windows et Ubuntu, avec leurs licences et sources.
2. Qualifier sur chaque système un MKV unique avec la piste AV2 et le PCM ou FLAC choisi. Vérifier la géométrie, le signal couleur, l’ordre et la chronologie des images, les échantillons audio et la synchronisation. Ouvrir la sortie dans un lecteur distinct de la chaîne de mesure.
3. Dans le parcours de Slimdeo, mesurer la qualité du fichier final complet. Exiger une taille totale strictement inférieure, publier sans écrasement et vérifier l’intégrité de l’original, y compris après un refus, une annulation ou une collision.
4. Élargir le corpus avant de qualifier d’autres profils ou de recommander des réglages. Les vidéos caméra Sony 4:2:2 10 bits avec timecode, métadonnées et LUT ont leur propre recette.

Le mode « Sans perte vérifié » demande une preuve d’égalité distincte sur toutes les données annoncées. [Invariants et extensions du modèle métier](modele-metier.md#extensions)
