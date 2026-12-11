# Ajouter une traduction

Le fichier [messages.properties](../src/main/resources/i18n/messages.properties) contient le texte anglais de référence. Le français est disponible dans [messages_fr.properties](../src/main/resources/i18n/messages_fr.properties).

1. Copie le fichier anglais dans le même dossier avec le suffixe de ta langue. Pour l’allemand, utilise `messages_de.properties`. Pour une variante régionale, utilise par exemple `messages_pt_BR.properties` ou `messages_fr_CA.properties`.
2. Enregistre le fichier en UTF-8. Traduis le texte à droite du signe `=` et garde les clés à gauche. Conserve les paramètres comme `{0}` et `{1}`. Tu peux changer leur ordre dans la phrase. Dans un message à paramètres, utilise l’apostrophe typographique `’` ou double l’apostrophe ASCII `''`.
3. Lance le test local et ouvre l’interface dans ta langue. Sous Windows, remplace `./mvnw` par `.\mvnw.cmd`.

```bash
./mvnw verify
./mvnw javafx:run "-Dapp.args=--language=de"
```

4. Propose ton fichier `.properties`. Maven l’inclut dans le build suivant et Java le trouve à partir de son nom.

Au lancement, l’application sélectionne la langue d’affichage du système. Une option `--language=pt-BR` permet de la choisir explicitement pour cette exécution. Pour chaque texte, Java recherche d’abord la variante régionale, puis la langue générale, puis le texte anglais. Les traductions partielles restent utilisables. Les boutons natifs du sélecteur de fichiers suivent la langue du système.

Les erreurs d’analyse sont traduites à partir d’un motif stable. Le diagnostic détaillé de `ffprobe`, lorsqu’il est disponible, conserve les mots de l’outil.
