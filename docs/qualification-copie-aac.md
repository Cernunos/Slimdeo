# Qualifier la copie AAC LC stéréo

## Parcours et périmètre

Importer un MKV ou un MP4, sélectionner **Copier** pour la piste audio, puis convertir. Le lot exerce une piste AAC LC stéréo à 32, 44,1 et 48 kHz. Les sources réservées utilisent une vidéo H.264 BT.709 en 4:2:0 8 bits au sein des deux conteneurs. Les contrôles vidéo et la politique de publication restent applicables à toutes les recettes. Un échec de preuve de la copie explique dans le détail que la piste AAC ou sa synchronisation n’a pas pu être vérifiée.

Avec **Analyser le lot**, la plage de taille finale est disponible pour les familles qualifiées avec le même profil H.264. Pour les sources MP4, l’estimateur vérifie une piste débutant à zéro sur la base de temps du taux d’échantillonnage, un premier paquet à zéro de 1 024 échantillons sans indication de priming, et une durée de piste alignée sur ces paquets. Le nombre de paquets déclaré, lorsqu’il est disponible, doit concorder. L’analyse des extraits et la mesure de taille aident à préparer le lot. La preuve intégrale est exécutée à chaque conversion.

## Chaîne de preuve

1. Vérifier la configuration et la disposition de la piste, puis comparer toutes les empreintes des paquets, leurs drapeaux et leurs données d’amorçage ou de fin. Comparer les PTS audio par rapport à la première image de chaque vidéo, avec la tolérance existante plafonnée à 1 ms. Les durées déclarées restent contrôlées.
2. Si une durée manque au premier paquet d’une copie AAC du profil exercé, contrôler la borne du paquet suivant et confronter toute durée déclarée à cette borne. Une durée nulle, négative ou invalide est un rapport explicite. Le contrôle des autres paquets reste intégral.
3. Dans ce cas, comparer les PTS et les comptes de chaque bloc de décodage de part et d’autre. Comparer ensuite le SHA-256 et la longueur des flux PCM F32LE stéréo décodés entièrement au taux natif. La conversion de présentation du PCM entrelacé conserve les échantillons flottants. Le nombre d’octets doit concorder avec les comptes par canal. Le PCM circule par tube et les rapports temporaires de chronologie sont nettoyés en cas de succès, de refus ou d’annulation.
4. Réserver la publication aux candidats strictement plus petits, conformes aux contrôles de pistes et de vidéo, et qui satisfont le VMAF intégral. Revalider la source et protéger les destinations occupées.

## Reproduction

Utiliser Java 25 et les outils vidéo de [la recette commune](qualification.md). Le générateur utilise un FFmpeg complet avec libx264 et encodeur AAC. Le nouveau payload embarqué contient le décodeur AAC, l’encodeur PCM F32LE et le muxeur brut F32LE nécessaires à la preuve. Générer chaque jeu dans un répertoire neuf. Le manifeste associe chaque source à son conteneur, son taux, sa recette et son SHA-256.

```bash
./mvnw --batch-mode -Dmedia.integration=true -Dav1.integration=true verify
mkdir -p target/benchmark-tools
javac -cp target/classes -d target/benchmark-tools tools/MeasureMkvSize.java tools/MeasureAacDecodedProof.java
for split in calibration reserve edge; do
  python3 tools/generate_aac_copy_corpus.py target/aac-corpus "$split" \
    --ffmpeg /chemin/vers/ffmpeg-complet --ffprobe /chemin/vers/ffprobe
  java -Dslimdeo.media.dir=/chemin/vers/media -cp target/classes:target/benchmark-tools \
    io.github.cernunos.slimdeo.infrastructure.ffmpeg.MeasureMkvSize \
    target/aac-corpus "$split" "target/aac-$split" 2
done
python3 tools/audit_aac_copy_audio.py --ffmpeg /chemin/vers/media/ffmpeg \
  --ffprobe /chemin/vers/media/ffprobe corpus target/aac-corpus/reserve target/aac-reserve
```

Le jeu de mise au point et la réserve ont des graines distinctes. La réserve contient 18 sources par couple conteneur et fréquence. Matroska alterne un encodage AAC natif et un remuxage depuis ADTS. Les variantes MP4 admissibles du banc sont remuxées d’ADTS sans liste d’édition. Le jeu de limites contient les MP4 natifs avec amorçage aux trois fréquences. Le banc de taille compare la formule du lot #34 à la taille effectivement publiée par la recette normale. L’audit indépendant vérifie les dates des paquets, les comptes et les empreintes sur les sorties publiées.

Pour mesurer le surcoût, lancer `io.github.cernunos.slimdeo.infrastructure.ffmpeg.MeasureAacDecodedProof <source> <sortie>` avec le même classpath et les mêmes outils sur un couple déjà publié. Le programme échauffe les deux voies puis alterne entre le décodage audio du candidat seul et la comparaison intégrale des deux médias sur cinq paires.

## Résultats

Mesures sur Debian 13 x64 avec Temurin 25.0.5.1+2 et FFmpeg/ffprobe n8.1.4-18 qualifiés. Les 18 sources de mise au point, 108 sources réservées et 3 sources de refus ont des empreintes distinctes. Une génération indépendante reproduit les 21 empreintes de mise au point et de refus. Le DEB de la #34 a publié 6 des 18 sources de mise au point. Les 12 autres ont échoué sur la durée du paquet. Les trois MP4 natifs ont été refusés.

| Réserve à la cible 95 | Publiées / essayées | Tailles couvertes | Erreur médiane / P90 | Largeur médiane | Biais médian |
| --- | ---: | ---: | ---: | ---: | ---: |
| MKV 32 kHz | 15/18 | 15/15 | 1,168 % / 5,090 % | 19,558 % | −1,100 % |
| MKV 44,1 kHz | 16/18 | 16/16 | 0,453 % / 4,517 % | 21,235 % | −0,144 % |
| MKV 48 kHz | 17/18 | 16/17 | 0,708 % / 4,439 % | 18,904 % | −0,090 % |
| MP4 sans priming 32 kHz | 17/18 | 17/17 | 0,188 % / 5,022 % | 21,132 % | −0,080 % |
| MP4 sans priming 44,1 kHz | 16/18 | 16/16 | 1,036 % / 3,629 % | 20,041 % | −0,072 % |
| MP4 sans priming 48 kHz | 16/18 | 16/16 | 0,573 % / 4,676 % | 20,006 % | −0,075 % |

Les six familles franchissent les seuils de la #34. Les onze refus de la réserve tiennent à la cible VMAF. Dix ont une estimation indisponible sur extraits, et un MP4 présente une plage qui prévoit un gain puis échoue à la preuve intégrale. Le banc observe zéro faux gain de taille. L’ancienne estimation vidéo seule a une erreur médiane de 52,836 à 59,314 % selon la famille. La plus forte erreur du nouveau centre, de 24,348 %, correspond à l’unique taille hors plage sur les MKV à 48 kHz.

Les 97 copies publiées conservent le SHA-256 du PCM et les nombres d’échantillons par canal. La durée du premier paquet du candidat est absente dans 85 de ces cas. L’écart maximal des PTS audio décodés relatifs à la vidéo est nul sur les MKV et de 0,499 ms sur les MP4. Les trois MP4 natifs du jeu de limites réintroduisent chacun 1 024 échantillons par canal et gardent l’estimation indisponible. Les trois restent refusés à la conversion.

Le surcoût médian apparié de la preuve audio complète par rapport au décodage du candidat seul est de +117,233 ms sur un MKV à 32 kHz, +124,311 ms sur un MKV à 44,1 kHz et +103,620 ms sur un MP4 à 48 kHz. Les couples ont des durées de 1,76 à 5,5 secondes. Chaque chronométrage alterne cinq paires après chauffe et porte sur la phase audio, hors encodage et VMAF. Ces résultats sont ceux de mires synthétiques et de deux formes d’entrée documentées.

## Refus exercés

Les mires reproductibles couvrent une durée déclarée fausse au premier paquet, une piste audio décalée de 25 ms avec le même PCM, les canaux intervertis, un paquet supprimé au milieu et une fin tronquée. Le test d’annulation arrête un décodage natif actif et vérifie le nettoyage. Le lot de conversion vérifie aussi le gain, le VMAF sur toute la vidéo et les empreintes de l’original et de la destination occupée.

Le parcours a été exercé au clavier à 760 × 660 dans les douze catalogues. Il couvre le choix de **Copier**, la publication d’un MKV, le refus du MP4 natif, le retour du focus au tableau et la lecture du motif via les attributs d’accessibilité du panneau de détail. Les deux originaux gardent leurs empreintes.
