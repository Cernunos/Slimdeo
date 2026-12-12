# Ajouter une traduction

Le fichier [messages.properties](../src/main/resources/i18n/messages.properties) contient le texte anglais de référence. L’application fournit douze langues d’interface.

| Choix | Code |
| --- | --- |
| Anglais, allemand, français, italien | `en`, `de`, `fr`, `it` |
| Espagnol, polonais, néerlandais, roumain | `es`, `pl`, `nl`, `ro` |
| Hongrois, tchèque, chinois simplifié, hindi | `hu`, `cs`, `zh-CN`, `hi` |

1. Copie le fichier anglais dans le même dossier avec le suffixe de ta langue. Pour le danois, utilise `messages_da.properties`. Pour une variante régionale, utilise par exemple `messages_fr_CA.properties`.
2. Enregistre le fichier en UTF-8. Traduis le texte à droite du signe `=` et garde les clés à gauche. Conserve les paramètres comme `{0}` et `{1}`. Tu peux changer leur ordre dans la phrase. Dans un message à paramètres, utilise l’apostrophe typographique `’` ou double l’apostrophe ASCII `''`.
3. Lance le test local et ouvre l’interface dans ta langue. Sous Windows, remplace `./mvnw` par `.\mvnw.cmd`.

```bash
./mvnw verify
./mvnw javafx:run "-Dapp.args=--language=de"
```

4. Propose ton fichier `.properties`. Maven l’inclut dans le build suivant et Java le trouve à partir de son nom.

L’application sélectionne la langue d’affichage du système au premier lancement. **Aide → Langue…** permet de choisir une autre langue, appliquée au redémarrage. L’option `--language=pl` prime pour une seule exécution. Le chinois traditionnel sans catalogue correspondant utilise l’anglais. Les boutons natifs du sélecteur de fichiers suivent la langue du système.

La CI découvre tous les catalogues livrés et compare leurs clés et paramètres à l’anglais à chaque exécution de `verify`. Quand un libellé est ajouté ou qu’un paramètre change, la vérification exige une mise à jour de chaque catalogue. La recette du paquet ouvre une fenêtre avec chaque catalogue. Le `.deb` demande les polices Noto distribuées par Ubuntu pour l’hindi et le chinois. L’assistant EXE et les fiches du Microsoft Store disposent de leurs propres traductions et recettes.

Les erreurs d’analyse sont traduites à partir d’un motif stable. Le diagnostic détaillé de `ffprobe`, lorsqu’il est disponible, conserve les mots de l’outil.
