# Comparer les recherches CRF

L’essai mesure avec l’encodeur, le vérificateur et les grilles CRF de Slimdeo. Il exécute la préparation, la mesure sur extraits, l’encodage complet et la vérification intégrale pour chaque réglage. Il applique à la même preuve les règles de publication des cibles VMAF 95, 97 et 99. Les candidats temporaires restent dans le dossier de l’essai et sont supprimés après la mesure. La génération synthétique recourt à `libx264`.

Construire la révision de référence avec le JDK 25. Utiliser les exécutables FFmpeg et FFprobe qualifiés pour Slimdeo, en suivant la [recette](../../docs/qualification.md).

```bash
./mvnw -DskipTests compile
python3 tools/crf-search-benchmark/benchmark.py /tmp/slimdeo-crf \
  --java /chemin/vers/jdk-25/bin/java \
  --classes target/classes \
  --media /chemin/vers/ffmpeg-et-ffprobe
```

Le dossier de sortie doit être neuf. `summary.json` contient les résultats par cible, méthode et vidéo. Les relevés par réglage se trouvent dans `grids`. `--jobs 3` accélère la campagne synthétique en exécutant plusieurs mesures simultanément. Conserver le même nombre de tâches pour comparer les durées entre deux campagnes. Les durées rejouées additionnent les temps natifs des opérations que chaque méthode aurait exécutées. Elles incluent la préparation et la vérification intégrale. Une campagne mesure chaque opération une fois et ne mesure pas un parcours de conversion de bout en bout avec journal et publication.

| Méthode | Premier essai | Suite |
| --- | --- | --- |
| `linear` | CRF le plus élevé de la recette | Descente successive jusqu’au premier extrait qui atteint la cible |
| `adaptive` | CRF le plus élevé | Dichotomie sur la grille de la recette |
| `history_seed` | CRF estimé à partir de l’historique disponible | Même dichotomie |
| `direct_history` | Encodage intégral au CRF estimé si disponible | Repli vers une qualité supérieure si la preuve intégrale le demande |

Les deux méthodes historiques démarrent comme `adaptive` quand l’estimation est indisponible. L’estimation utilise les CRF publiés avec la même recette et le même codec source. On retient les groupes les plus proches en bits par pixel et par image, avec deux groupes au minimum et cinq votes au maximum. La médiane basse donne le CRF estimé. Pour toute méthode, un échec en qualité ou en chrominance déclenche un contrôle intégral au CRF suivant de la grille si un réglage reste disponible. La publication repose sur la décision du domaine pour la vidéo entière. `gain_percent` rapporte le gain aux originaux des sorties publiées et `batch_gain_percent` aux originaux de tous les résultats testés.

La génération synthétique produit six sources d’apprentissage, puis sept sources indépendantes de test. Un corpus privé facultatif peut être lu avec `--corpus /chemin/vers/corpus.tsv`. Les colonnes sont séparées par des tabulations.

| Colonne | Contenu |
| --- | --- |
| `id` | Identifiant alphanumérique anonyme et unique pour chaque clip |
| `group` | Identifiant commun à une séance, aux clips proches et aux variantes d’une même prise |
| `path` | Chemin local, absolu ou relatif au manifeste |
| `profile` | Libellé technique stable et facultatif pour limiter l’apprentissage aux sources comparables, par exemple un même appareil, une même orientation effective et une même plage dynamique |
| `order` | Rang chronologique entier facultatif, commun à une même journée de capture. Avec cette colonne, seuls les groupes de rang strictement inférieur peuvent servir à l’apprentissage |

Sans `order`, l’apprentissage exclut l’ensemble du groupe de la vidéo testée. Cette comparaison rétrospective donne une indication de faisabilité. Pour simuler un usage au fil des imports, renseigner `order` et inclure des lots de jours différents avec des vidéos longues représentatives. Les fichiers sources, les chemins, le manifeste de corpus privé et les journaux natifs restent locaux. Le résumé utilise les identifiants `id` pour les résultats individuels.

La dichotomie suppose que le score des extraits augmente quand le CRF diminue. Le résumé dénombre les inversions observées sur la grille. Une preuve intégrale protège la qualité du fichier publié. Une inversion peut faire perdre un réglage plus compact et il faut comparer les octets et les décisions de publication, en plus du nombre d’essais.
