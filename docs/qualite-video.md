# Lire le résultat de qualité d’une conversion

Slimdeo publie une vidéo plus petite après comparaison de la source et du candidat sur toutes les images. Il contrôle aussi la géométrie, la colorimétrie déclarée, la chronologie et les pistes. **97 points VMAF mesurent une qualité perceptuelle estimée par le modèle. L’égalité des images décodées exige une comparaison de leurs pixels.**

## Ce que vérifie la bêta AV1

| Étape | Contrôle |
| --- | --- |
| Recherche de réglage | Mesure sur des extraits pour sélectionner un réglage. Le candidat assemblé doit ensuite passer la vérification intégrale. |
| Décodage et chronologie | Comparaison du nombre, de l’ordre, des horodatages relatifs et des durées des images décodées. Tolérance d’au plus une milliseconde liée aux horloges des conteneurs. |
| Géométrie et signal | Vérification des dimensions, du format de pixels, du rapport de pixels, de la plage de signal, de la matrice, du transfert, des primaires et de la position de la chrominance. |
| Audio | Vérification des paquets et de leur chronologie en mode copie. En mode PCM ou FLAC, contrôle de la fréquence, des canaux, des échantillons de la référence signée 24 bits, de leur nombre et du calage sur la vidéo. Pour l’AAC, la référence est le signal décodé sur la durée présentée. |
| Qualité perceptuelle | Comparaison VMAF de chaque image du candidat et de l’image source correspondante, avec le modèle `vmaf_v0.6.1`. Le nombre de scores doit correspondre au nombre d’images validées. |
| Publication | Tous les contrôles média doivent réussir, le score global doit atteindre le seuil choisi avant l’arrondi d’affichage et le nombre total d’octets doit diminuer. L’empreinte de l’original est reconfirmée avant de donner un nom définitif à la sortie, avec création exclusive de ce nom. |

La mesure s’effectue à la profondeur native pour le 4:2:0 et le 4:2:2 qualifiés. En conservation du signal Log, elle compare les valeurs décodées de ce signal. En rendu Rec.709, elle compare la sortie à la source déjà traitée avec la LUT approuvée. Le score évalue alors la compression du rendu choisi. Le comparatif visuel automatique est disponible pour le rendu conservé. [Périmètre et règles de publication](modele-metier.md)

## Ce que le score permet de conclure

Le seuil **95, 97 ou 99** est exprimé en points VMAF. Ce score dépend du modèle et des conditions de visionnage qu’il représente. Le modèle utilisé par Slimdeo a été entraîné pour un téléviseur 1080p vu à trois hauteurs d’écran. Le même seuil a une interprétation différente sur de la 4K ou sur des images de basse définition mesurées à leur résolution native. [Modèles VMAF v0 de Netflix](https://github.com/Netflix/vmaf/blob/master/resource/doc/models_v0.md) · [FAQ de Netflix](https://github.com/Netflix/vmaf/blob/master/resource/doc/faq.md)

Le rapport affiche trois lectures complémentaires.

- **La moyenne globale** sert à la décision de publication. Elle peut rester élevée quand une dégradation affecte une petite partie de la vidéo.
- **Le 5e centile par image** indique le niveau dans le bas de la distribution. Un défaut concentré sur moins de 5 % des images peut laisser cet indicateur élevé.
- **La fenêtre glissante la plus faible d’environ une seconde** situe un passage pour l’examen. Le comparatif montre une même image décodée des deux côtés. L’examen du mouvement et des variations dans le temps demande de visionner la séquence.

Le test natif encode un clip synthétique de 30 secondes avec une seconde volontairement floutée. Quand le flou touche uniquement la luminance, la moyenne atteint **97,51**, le 5e centile **99,77** et la fenêtre de 11 à 12 secondes **25,61** avec le FFmpeg épinglé sous Linux. La sortie est plus petite et passe au seuil de 97. Le test contrôle aussi la variante qui floute fortement la chrominance. Le garde-fou couleur la refuse alors que le score global atteint la cible. Dans les deux cas, le rapport localise le passage et le fichier source reste intact. [Test d’intégration de fidélité AV1](../src/test/java/io/github/cernunos/slimdeo/infrastructure/ffmpeg/Av1FidelityIntegrationTest.java)

Slimdeo vérifie les informations de couleur et mesure aussi les plans de chrominance décodés. Le garde-fou vise les altérations fortes. Netflix explique que VMAF v0 utilise des caractéristiques fondées sur la luminance et mesure mal le *banding*, ces paliers visibles dans un dégradé. [Qualification de chrominance](qualification-chrominance.md) · [Présentation technique de VMAF v1](https://netflixtechblog.com/vmaf-v1-good-is-not-good-enough-60d7e4244ea8)

## Qualifier un contrôle plus exigeant

1. Constituer un corpus réel autorisé et figé, avec mouvement rapide, textures fines, grain, dégradés, ombres et texte. Conserver les références, les conditions de lecture, la version de FFmpeg, le modèle et les réglages.
2. Examiner en A/B à l’aveugle des séquences synchronisées sur les écrans et à la distance représentatifs du profil. Inclure les passages faibles détectés, les transitions et des plans qui paraissent bons dans le rapport. Noter les écarts visibles et leur localisation.
3. Comparer les jugements avec la moyenne, le 5e centile et les fenêtres glissantes. Tester VMAF v1 et des mesures complémentaires de chrominance ou de paliers sur le même corpus. Séparer la calibration d’un seuil local de sa validation sur des clips indépendants. Mesurer les défauts qui passent, les sorties rejetées à tort, le gain de taille et le coût de vérification avant de changer la règle de publication. [Modèles VMAF v1](https://github.com/Netflix/vmaf/blob/master/resource/doc/models_v1.md)
4. Pour une qualification **sans perte**, comparer image par image tous les plans dans leur format natif, avec le nombre d’images, l’ordre, les horodatages rationalisés et les métadonnées qui déterminent le rendu. Appliquer le même contrôle aux échantillons audio dans leur représentation et leur disposition d’origine. Un outil d’empreintes par image convient si le flux comparé conserve explicitement le format natif. Publier le périmètre de l’égalité démontrée et mesurer séparément le gain réel. [Documentation FFmpeg de framehash](https://ffmpeg.org/ffmpeg-formats.html#framehash)
