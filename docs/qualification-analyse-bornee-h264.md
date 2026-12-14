# Analyse bornée des MP4 H.264 locaux

La référence est `main` après fusion de la PR #48 (`f08fe0a`). Dans le banc précédent, un H.264 1080p de 180 s demandait 15,954 s d’analyse, dont 10,071 s d’inspection. Le contrôle intégral des images précédait donc les trois extraits. Les lectures SHA-256 avaient déjà été retirées de l’analyse indicative. [Banc de la PR #42](qualification-analyse-medias-locaux.md)

## Contrat dans le brouillon

Dans **Analyser**, le profil borné lit les métadonnées et décode un préfixe. Il recherche ensuite les mêmes extraits et réglages que le parcours d’origine avec les limites décrites ci-dessous. Le tableau précise que le contrôle du reste de la vidéo, des pistes et de la qualité intégrale aura lieu à la conversion. Si une limite empêche une mesure fiable, il affiche un résultat partiel et conserve les coûts des étapes effectuées. Une ligne partielle ne fournit pas de score ni de projection extrapolée. Le contrôle d’identité de la source s’applique aussi à ce résultat.

Dans **Convertir**, le parcours valide intégralement les sources et les candidats, garde le même réglage de sélection, assure le calage et les pistes, puis exige un gain strict de taille et le VMAF intégral. La revalidation et les empreintes protégées restent appliquées. La durée déclarée et le préfixe issus d’une analyse ne servent pas à approuver la publication.

| Entrée ou résultat | Traitement |
| --- | --- |
| MP4 local H.264 SDR progressif, muet ou une piste AAC LC stéréo qualifiée | Précontrôle borné à partir de deux minutes, ou lorsqu’un fichier MP4 d’au moins 1 Gio doit voir sa durée corroborée. Le parcours garde le rendu d’origine. |
| Courte vidéo ou recette hors périmètre | Contrôles de compatibilité et parcours d’analyse existants. |
| Piste supplémentaire incompatible ou signal refusé | Motif de piste ou signal existant. |
| Index insuffisant, durée incohérente, accès trop coûteux aux extraits | Résultat partiel lorsque le budget empêche de corroborer l’analyse. |
| Corruption hors du préfixe et des extraits | Diagnostic possible à la validation complète. Une mesure sur extraits ne peut pas obtenir d’autorisation de publication. |
| Source remplacée ou indisponible sur disque | Diagnostic d’identité ou de téléchargement requis. L’analyse suit les contrôles d’ouverture de la source locale. |
| Annulation | Arrêt des commandes natives et fermeture de l’espace d’analyse. Aucun résultat obsolète n’est réappliqué au brouillon. |

## Limites de travail

Le parcours commence dans une source locale ouverte par le contrôle existant. Il lit les positions et tailles des boîtes ISO/MP4 sans traverser leurs charges média. Les types de piste et les descriptions de `stsd` identifient un MP4 non fragmenté, avec une seule description vidéo `avc1` 4:2:0 sur 8 bits et, au plus, une piste `mp4a` admissible. Les autres codecs conservent leur parcours d’analyse. La lecture borne le nombre de boîtes, le `moov` à 8 Mio et l’enveloppe des premiers échantillons déclarés à 32 Mio. Le précontrôle FFprobe borne sa découverte à 2 Mio et 32 paquets, puis demande un préfixe de 128 paquets. Le lanceur borne le rapport à 1 Mio et la commande à 12 s. Les images du préfixe sont rapprochées de la cadence, du signal, de l’origine et de la durée déclarés. Le nombre d’images de l’ensemble du fichier reste un compte déclaré à ce stade. [Intervalles de lecture de FFprobe](https://ffmpeg.org/ffprobe.html)

Chaque fenêtre d’extrait borne la sonde à 640 paquets, avec une commande de 4 s au plus et un préroulage admissible de 6 s. L’extraction FFV1 utilise les mêmes positions et les mêmes filtres qu’auparavant, avec un plafond de 12 s par extraction et de 192 Mio par référence. La recherche d’un CRF et le VMAF sur extraits partagent une échéance de 90 s avec la préparation des fenêtres. La préparation vérifie les compteurs d’octets natifs après les commandes de sondage et d’extraction et s’arrête au seuil de 320 Mio. La dernière commande peut dépasser ce seuil. Les plafonds de paquets et de temps bornent son travail. Les deux sondes d’en-tête qui identifient la recette et préparent ses références ont chacune un délai de 4 s pour ce parcours. Les commandes et les extraits restent identiques quand la limite est respectée.

La projection MKV muette peut utiliser le compte déclaré corroboré par la durée et les extraits. Dans le profil AAC, la projection reste indisponible après le précontrôle borné, car la méthode existante mesure toute la piste copiée. L’estimation vidéo éventuelle reste une extrapolation sur extraits.

## Banc de référence et preuve

Les sources réservées sont des MP4 synthétiques de 3, 10 et 30 minutes. Le témoin de 30 minutes dépasse 1 Gio en **paquets H.264 vidéo réels**. Les mires de mise au point sont générées avec des séquences distinctes. Les conversions du témoin muet de 3 minutes et du témoin AAC de 10 minutes ont été déclarées avant les mesures. Les divergences d’analyse sont consignées avec leur rejeu. [Protocole avant et après](qualification-analyse-bornee-banc.md)

## Résultats sur la réserve

Les résultats utilisent trois paires alternées après chauffe, à outils et recette identiques. Les trois sources atteignent la cible. Les scores sur extraits et CRF sont identiques entre `main` et le candidat. Le corpus contient réellement 1 365 372 208 octets de paquets H.264 sur la mire de 30 minutes. [Inventaire et empreintes des mires](mesures-analyse-bornee-corpus.tsv)

| Source | Temps total avant, médiane [étendue] | Temps total après, médiane [étendue] | Gain médian | CRF et VMAF sur extraits |
| --- | ---: | ---: | ---: | --- |
| 3 min, sans audio | 2,018 s [1,968–2,758] | 1,721 s [1,247–2,062] | 14,7 % | 38 · 99,562192 |
| 10 min, AAC stéréo copié | 10,016 s [9,808–10,037] | 2,755 s [2,694–2,948] | 72,5 % | 38 · 95,869879 |
| 30 min, sans audio | 48,981 s [47,803–49,845] | 8,793 s [8,431–9,038] | 82,0 % | 32 · 96,655681 |

Le précontrôle médian passe de 0,698 à 0,069 s sur la mire de 3 min, de 6,899 à 0,049 s sur celle de 10 min et de 39,005 à 0,138 s sur celle de 30 min. La recherche sur extraits varie respectivement de 1,325 à 1,630 s, de 3,055 à 2,688 s et de 9,958 à 8,632 s. Sur 30 min, le pic logique médian du précontrôle passe de 9 374 671 octets à zéro et celui de l’échantillonnage de 23 432 066 à 14 057 395 octets. Les pics sont ceux observés par l’échantillonneur de l’espace de travail. [Protocole et détails par passage](qualification-analyse-bornee-banc.md)

| Source | Octets JVM sur la source, avant → après | Octets natifs sur la source, avant → après | Images vidéo rapportées par ffprobe, avant → après | Images source décodées par FFmpeg, avant → après |
| --- | ---: | ---: | ---: | ---: |
| 3 min | 0 → 860 | 33 612 177 → 27 777 264 | 1 800 → 128 | 111 → 111 |
| 10 min | 0 → 1 656 | 563 891 236 → 51 680 843 | 9 000 → 31 | 166 → 164 |
| 30 min | 0 → 860 | 1 376 587 260 → 66 960 211 | 36 000 → 128 | 216 → 216 |

Le passage instrumenté est distinct des chronos. Les octets de la JVM proviennent de JFR. Les compteurs AVIO décrivent les lectures logiques des processus natifs ouvrant la source, relectures comprises. FFprobe expose ici les images de son rapport et pas les éventuels décodages internes de découverte. Les statistiques FFmpeg incluent le préroulage des extractions. Le calcul historique de la projection AAC parcourt aussi le conteneur, ce qui explique une partie de la différence d’octets du témoin de dix minutes.

La plage MKV est inchangée sur les deux témoins muets. Le témoin AAC de 10 min atteint la cible, avec une seule abstention sur la projection du MKV. La plage historique de 42 280 307 à 60 994 419 octets couvrait une sortie réelle de 56 266 232 octets. Ce retrait d’information est mesuré séparément du gain de temps. La mire de 30 min gardait son verdict, son réglage, son score et sa plage. Le rejeu intégral suit le sous-ensemble déclaré au gel du corpus et couvre l’écart d’estimation observé.

### Conversion intégrale des témoins déclarés

| Témoin | Images intégralement vérifiées | Source → MKV (octets) | CRF | VMAF intégral des deux révisions |
| --- | ---: | ---: | ---: | ---: |
| 3 min, sans audio | 1 800 | 30 700 825 → 5 281 169 | 38 | 99,728438 |
| 10 min, AAC copié | 9 000 | 281 669 231 → 56 266 232 | 38 | 96,963729 |

Les deux révisions produisent les mêmes tailles et scores, après les contrôles de lecture, de géométrie, de chronologie, de couleur et de pistes. À chaque passage, la destination occupée est refusée et son empreinte et celle de la source restent identiques. L’audit natif indépendant retrouve 28 801 024 échantillons par canal, le même SHA-256 du PCM F32LE et un écart maximal de 0,333… ms sur les PTS audio relatifs. La fin audio est identique. Les empreintes des conteneurs MKV sont relevées pour les deux publications. [Conversions et preuve audio](mesures-analyse-bornee-conversions.tsv)

Le programme reproduit ces conversions avec les témoins déclarés dans `inventory.tsv`. Le dossier de sortie doit être neuf. La mesure de durée de conversion est indicative et extérieure à la série appariée d’analyse.

```bash
"$JAVA_HOME/bin/java" -Dslimdeo.media.dir="$SLIMDEO_MEDIA" --class-path "$SLIMDEO_CLASSES" \
  tools/MeasureBoundedAnalysisConversions.java corpus-long sorties-neuves > conversions.tsv
python3 tools/audit_aac_copy_audio.py --ffmpeg "$SLIMDEO_MEDIA/ffmpeg" --ffprobe "$SLIMDEO_MEDIA/ffprobe" \
  pair corpus-long/r10-aac.mp4 sorties-neuves/r10-aac.mkv
```

## Cas limites et clavier

- Un GOP de 120 s et une durée de conteneur incohérente donnent un résultat partiel. Le GOP long reste convertible après validation complète.
- Une image clé corrompue à 22 s, hors des trois extraits, laisse l’analyse à la cible. La conversion refuse la chronologie au décodage intégral. Les originaux et la destination occupée conservent leurs empreintes.
- Une piste audio supplémentaire garde son motif de refus. Le test de remplacement conserve la taille et la date de modification. Sous Windows, l’analyse demande aussi l’identifiant natif du fichier avec un accès aux seules métadonnées. Sur un volume sans identifiant fourni par Windows, elle utilise les attributs disponibles dans Java. La conversion vérifie toujours l’empreinte intégrale.
- Sous Linux, l’annulation de l’extraction FFV1 arrête le processus natif et nettoie l’espace d’analyse. Sous Windows, le test attribue le drapeau local Offline à un MP4 et appelle **Analyser** directement. Ce test exerce le contrôle Win32 d’ouverture et le diagnostic de téléchargement requis.

Sous Linux/Xvfb avec JavaFX et FFmpeg natif du DEB #40, les douze catalogues passent à 760 × 660 sur les mêmes trois MP4 synthétiques. Le parcours au clavier ouvre une collection, analyse une mire de 124 s à la cible, identifie un GOP long partiel et distingue le refus `gpmd`. Il vérifie la lecture et la copie du diagnostic, le retour du focus par F6 et l’invalidation des résultats lorsque la cible change. La portion visible de la ligne mesure 48 px et le détail 64 à 99 px. Aucun lot et aucun MKV ne sont créés par l’analyse. Les empreintes restent intactes. L’exercice graphique sur poste Windows et la lecture avec une technologie d’assistance restent à réaliser.
