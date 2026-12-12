# Développement

- Travaille par lot cohérent. Mets à jour le code, les tests et la documentation associés dans le même lot.
- Applique les frontières de [l’architecture](docs/architecture.md). JavaFX appelle l’application. Les règles métier résident dans le domaine. Les outils externes et le système de fichiers sont pilotés par l’infrastructure. Le démarrage assemble les implémentations.
- Donne des noms explicites aux objets, place leurs invariants au plus près des données qu’ils protègent et introduis une abstraction quand un besoin concret la justifie. Le [modèle métier](docs/modele-metier.md) définit le périmètre et les invariants de la conversion.
- Garde les tests ArchUnit dans le build. Lance le test ciblé, puis `./mvnw verify -Dmedia.integration=true -Dav1.integration=true` avec les outils vidéo qualifiés. Sous Windows, emploie `.\mvnw.cmd verify "-Dmedia.integration=true" "-Dav1.integration=true"`. Les tests d’intégration utilisent des médias synthétiques.
- Préserve les fichiers originaux. Teste le refus d’écraser une destination existante, la qualité mesurée et le gain de taille dans les scénarios de conversion concernés. Toute future option de suppression de l’original est une préférence explicite et désactivée par défaut.
- Qualifie les paquets en suivant [la recette Windows et Ubuntu](docs/qualification.md). Consigne les résultats observés et toute limite du périmètre testé.
