# Recette AV1 sur une vidéo filmée

## Source et préparation

La vidéo `Elephant.webm` d’OJjnr a été filmée au parc national de Mole et publiée sous CC0 1.0. Wikimedia Commons fournit le fichier d’origine de 16 551 398 octets et son empreinte SHA-1 `2468c1242b1365ecbc2af9a8c63556b29e0923c9`. Le téléchargement a été contrôlé contre ces références. Son SHA-256 `a3fe16885785956d1316059d6a7f0e9d2f13161e526a59dcc73d3b1cf19994df` est épinglé par le script. [Notice et licence du fichier](https://commons.wikimedia.org/w/index.php?title=File:Elephant.webm&oldid=1227576977)

`python3 packaging/prepare-real-media.py chemin/entree.mkv` prépare une entrée à l’aide du FFmpeg disponible dans le `PATH`. Le fichier est créé sous un nom libre dans un dossier existant. Le script extrait les 100 premières images après mise à 25 images par seconde, réduit la définition à 640 × 360 et encode ces images en FFV1. L’entrée préparée contient une seule piste vidéo Matroska SDR 8 bits 4:2:0. La piste Vorbis de l’original est écartée pour isoler la chaîne vidéo. Les médias de test du moteur couvrent les recettes audio.

Cette préparation conserve les images filmées et constitue une référence compatible et reproductible pour le test. Le scénario valide une conversion FFV1 vers AV1 dans le profil Slimdeo actuel. La qualification de l’original VP9/Vorbis en entrée native demande son propre essai.

## Mesures observées sur le moteur

Essai Linux du 11 décembre 2026 avec Java 25.0.2, le FFmpeg épinglé par la CI et le moteur du lot 04. L’extrait a été traité avec une cible de 95 points VMAF.

| Mesure | Résultat |
| --- | ---: |
| Taille de l’entrée préparée | 20 044 787 octets |
| Taille de l’AV1 publié | 1 101 476 octets |
| VMAF global sur les 100 images | 96,054534 |
| 5e centile du VMAF par image | 91,31 |
| Fenêtre la plus faible, de 0,32 s à 1,32 s | 94,7568816 |
| Images décodées avec une empreinte différente | 100 sur 100 |

L’empreinte de l’entrée préparée est restée identique. Le gain de taille est calculé par rapport à cette entrée FFV1. Dans cet essai, le score global atteint la cible et la fenêtre la plus faible reste sous le seuil. Les empreintes contrôlent l’égalité numérique des échantillons de pixels. La visibilité des écarts s’évalue par observation et par des mesures perceptuelles.

## Contrôle du paquet installé

La recette du paquet utilise l’entrée filmée préparée, exige une publication AV1 avec un score global d’au moins 95, une taille strictement réduite et une empreinte d’entrée inchangée. Les valeurs du tableau sont les mesures du moteur observées localement. Les résultats des installateurs se lisent dans leurs tâches de qualification.
