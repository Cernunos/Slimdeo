# Comparer les recherches CRF

## Comparaison chronologique

Le banc chronologique compare la recherche de référence et deux ordres expérimentaux qui protègent les premiers essais. L’un des deux peut consulter les publications intégralement vérifiées d’un lot antérieur de même cible. Les états de calibration sont isolés des évaluations. La campagne produit un `summary.json` anonymisé avec les temps par étape, les verdicts, les preuves et les observations sur les conseils. [Protocole et décision](../../docs/qualification-crf-historique.md)

```bash
./mvnw -DskipTests compile
python3 tools/crf-search-benchmark/generate_history_corpus.py /tmp/crf-chronologie
python3 tools/crf-search-benchmark/compare_history.py /tmp/crf-historique \
  --corpus /tmp/crf-chronologie/corpus.tsv --chronology /tmp/crf-chronologie/chronology.tsv \
  --classes target/classes --targets 95 97 99 --repeats 3 --mixed-batch
```

Le comparateur chronologique utilise Python 3.11 ou ultérieur. Le corpus contient une cohorte `history` et une cohorte `reserve`. Le TSV de chronologie associe chaque groupe à un `capture_order`. Les rangs de la réserve sont strictement postérieurs à ceux de l’historique. Utiliser des identifiants anonymes et conserver les originaux, les manifestes et les journaux de calibration localement. Le résumé ne porte que les groupes anonymes, les métriques et les motifs. Pour exercer une date de coupure qui exclut davantage de mesures de calibration, utiliser `--cutoff-lag-seconds` sur une campagne distincte.

## Conversions de bout en bout

Le banc de lots exécute la planification, la conversion, la publication et le rapport de Slimdeo. Il compare deux recherches à cible, recette et source identiques. Chaque mesure utilise un nouveau lot et une nouvelle destination. L’ordre peut changer entre répétitions pour équilibrer les effets de cache. La recherche adaptative est compilée uniquement dans le répertoire du banc. [Protocole et décision](../../docs/qualification-recherche-crf-bout-en-bout.md)

Préparer le JDK 25 et les deux outils natifs qualifiés dans le `PATH`, puis compiler l’application. Le répertoire utilisé pour les sources et celui des résultats doivent être neufs.

```bash
./mvnw -DskipTests compile
python3 tools/crf-search-benchmark/generate_batch_corpus.py /tmp/crf-sources
python3 tools/crf-search-benchmark/compare_batches.py /tmp/crf-resultats \
  --corpus /tmp/crf-sources/corpus.tsv --classes target/classes \
  --targets 95 97 99 --repeats 2 --processors 4 --mixed-batch
```

Le manifeste peut désigner des originaux locaux. Il contient les colonnes `id`, `group`, `path`, `profile` et `cohort` séparées par une tabulation. Utiliser des identifiants anonymes. Rassembler dans un groupe toutes les variantes et prises proches. `--processors` fixe le parallélisme annoncé par la JVM. Le contexte natif est propre à l’hôte et commun aux deux parcours. Exécuter un seul banc mesuré à la fois sur un hôte.

`summary.json` contient les paires, les métriques par ligne et les agrégats. Les manifestes, sorties et journaux de travail restent locaux. Par défaut, les conversions mesurées libèrent les sorties et les états de travail une fois les preuves lues. `--keep-work` les conserve pour le diagnostic. Un refus de conversion peut être un résultat mesuré. Un processus incomplet ou une violation des invariants rend la campagne incomplète. Les écarts de verdict ou de taille entre stratégies restent visibles même lorsque la campagne est complète.

## Rejeu sur la grille complète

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
