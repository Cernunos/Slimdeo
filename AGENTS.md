# Développement

- Travaille par lot cohérent. Mets à jour le code, les tests et la documentation associés dans le même lot.
- Applique les frontières de [l’architecture](docs/architecture.md). JavaFX appelle l’application. Les règles métier résident dans le domaine. Les outils externes et le système de fichiers sont pilotés par l’infrastructure. Le démarrage assemble les implémentations.
- Donne des noms explicites aux objets, place leurs invariants au plus près des données qu’ils protègent et introduis une abstraction quand un besoin concret la justifie. Le [modèle métier](docs/modele-metier.md) définit le périmètre et les invariants de la conversion.
- À la revue, lis le chemin complet de l’action jusqu’à son résultat enregistré. Vérifie que le nom et les paramètres de chaque opération expliquent son effet. Quand une classe cumule des responsabilités qui évoluent séparément, isole celle que le changement rend difficile à comprendre ou à tester.
- Pour un parcours d’interface modifié, vérifie les actions au clavier, le focus, les noms et états accessibles, la taille minimale et une langue aux libellés longs. Vérifie que le retour affiché explique la décision, les mesures et la prochaine action possible. Consulte la [recette](docs/qualification.md).
- Pour un changement qui touche l’import, le tableau ou la file, exerce aussi un lot représentatif en volume. Mesure l’étape concernée avant et après quand tu optimises. Consigne dans la PR le scénario exécuté, les résultats observés et les limites de la qualification.
- Garde les tests ArchUnit dans le build. Lance le test ciblé, puis `./mvnw verify -Dmedia.integration=true -Dav1.integration=true` avec les outils vidéo qualifiés. Sous Windows, emploie `.\mvnw.cmd verify "-Dmedia.integration=true" "-Dav1.integration=true"`. Les tests d’intégration utilisent des médias synthétiques.
- Garde le [contrôle de complexité Java](docs/qualite-java.md) dans le build. Pour un dépassement, examine d’abord les responsabilités et les branches du code. Quand un refactoring réduit une mesure héritée, retire son plafond particulier ou abaisse-le à la valeur obtenue.
- Préserve les fichiers originaux. Teste le refus d’écraser une destination existante, la qualité mesurée et le gain de taille dans les scénarios de conversion concernés. Toute future option de suppression de l’original est une préférence explicite et désactivée par défaut.
- Qualifie les paquets en suivant [la recette Windows et Ubuntu](docs/qualification.md). Consigne les résultats observés et toute limite du périmètre testé.

## Préparation du lot suivant

À la fin de chaque lot, vérifie l’état de `main`, de la PR et de la feuille de route. Propose un prompt prêt à copier pour le prochain lot et explique la priorité retenue à partir des besoins et des résultats observés.

Un bon prompt précise le dépôt et la révision de départ, le problème à résoudre, le parcours attendu, le périmètre et les critères d’acceptation. Il énonce les invariants de sûreté et de compatibilité, les cas limites à tester, les preuves à consigner et les livrables attendus. Il demande de distinguer les essais réalisés, leurs mesures et les limites de qualification. Termine le prompt par la même demande pour le lot qui le suivra, en rappelant ces critères.
