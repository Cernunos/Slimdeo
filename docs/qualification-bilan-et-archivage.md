# Bilan des économies, temps et gestion des originaux

## Lire le bilan du lot

Le **Bilan du lot** affiche côte à côte le pourcentage de gain et les Mo économisés si seuls les MKV sont conservés. **Par type de fichier…** permet de comparer ces deux chiffres par codec et orientation affichée. La même vue s’ouvre depuis un rapport de l’historique.

Chaque profil indique le nombre de sorties encore vérifiées sur le nombre de vidéos du profil, les tailles avant et après et la plage de VMAF intégral mesurée. La rotation déclarée intervient dans l’orientation. Une ancienne ligne qui ne fournit pas de type reste comptée avec un profil non renseigné.

Chaque pourcentage divise la somme des octets gagnés par la somme des tailles d’origine des sorties vérifiées et mesurées. Un MKV absent, remplacé ou inaccessible ne contribue pas au gain affiché. Un résultat refusé reste visible dans le bilan des décisions. Les Mo de cette vue sont décimaux, soit un million d’octets.

La colonne **Temps de traitement** est triable. Pour chaque conversion terminée, elle additionne les durées des étapes enregistrées, notamment la recherche sur extraits, l’encodage et la vérification intégrale. Le lot cumule les mesures disponibles, y compris celles des conversions refusées. Ce cumul exclut l’attente en file, les pauses entre traitements et les étapes sans mesure. Lorsque des mesures manquent, le bilan indique combien de fichiers terminés ont été mesurés. Un rapport sans aucune durée disponible l’indique explicitement.

| Profil du lot Pixel de référence | Sorties vérifiées | Gain sur la taille cumulée | Économie avec les MKV seuls |
| --- | ---: | ---: | ---: |
| HEVC paysage | 3/3 | 73,14 % | 237,83 Mo |
| HEVC portrait | 4/4 | 60,99 % | 18,61 Mo |
| H.264 portrait | 2/2 | 42,79 % | 2,39 Mo |
| **Lot** | **9/9** | **71,64 %** | **258,83 Mo** |

Ce relevé applique le calcul aux neuf conversions vérifiées avec la version de référence. Les deux H.264 portrait sont des Motion Photo dans ce corpus. [Recette Pixel](qualification-pixel-mett.md#mesures-sur-les-neuf-originaux)

## Archiver après une conversion réussie

Depuis le résultat d’un lot terminé ou son rapport dans l’historique, choisis **Actions → Archiver les fichiers originaux…**, choisis le dossier parent puis confirme le déplacement. Une action crée un répertoire `Slimdeo-originaux-…` sous ce dossier. Chaque original déplacé a son propre sous-dossier, ce qui conserve les noms même si deux vidéos portent le même nom. Le bilan d’archivage indique les fichiers déplacés et les causes des déplacements qui n’ont pas abouti.

La conversion garde l’original à son emplacement. Au moment de l’archivage, Slimdeo contrôle de nouveau les empreintes de l’original et du MKV enregistré. Il écrit et vérifie une copie d’archive avant de retirer l’original de son emplacement. Une sortie absente, modifiée ou indisponible laisse l’original en place. Une vidéo en attente dans un autre lot actif reste aussi à son emplacement. L’arrêt de l’archivage conserve les déplacements qui sont déjà terminés.

Déplacer les originaux dans un dossier du même volume change leur emplacement et libère **0 Mo par le déplacement** sur ce volume. Un dossier d’archive sur un autre volume libère la place occupée par les originaux sur le volume source et la consomme sur le volume d’archive. Si les MKV sont sur le volume source, leur taille entre dans le bilan de ce volume. Le gain affiché compare des tailles logiques de fichiers, avec l’hypothèse des MKV seuls.

### Retrouver ou restaurer un original

Le dossier `media` contient la vidéo archivée sous son nom d’origine. Le reçu local `original.properties` indique l’ancien emplacement dans `source`, le chemin archivé dans `archive` et le SHA‑256 dans `sha256`. Pour restaurer un fichier, compare son empreinte au reçu et recopie-le à son ancien emplacement après avoir vérifié que celui-ci est libre. Les reçus appartiennent à l’archive locale et contiennent ses chemins. L’export anonymisé du lot reste réservé à ses données de diagnostic.

Si un déplacement est interrompu après le renommage temporaire de l’original, le reçu indique aussi le fichier à vérifier à la clé `holding`. Utilise le reçu et les empreintes pour identifier les copies avant de choisir laquelle restaurer. Conserve les deux fichiers en cas de divergence ou de collision.

Un ZIP du dossier permet de regrouper les archives après le déplacement. Sur les neuf MP4 du lot Pixel, Deflate niveau 6 a économisé 574 665 octets sur 361 281 296 octets, soit **0,57 Mo (0,16 %)**.

## Mettre les originaux à la corbeille

**Actions → Supprimer les fichiers originaux…** agit sur les originaux du lot dont la conversion a abouti. Après confirmation, Slimdeo contrôle de nouveau l’original et le MKV, puis demande un déplacement récupérable à la corbeille système. En cas d’indisponibilité de la corbeille, Slimdeo préserve le fichier à son emplacement et indique la cause dans le bilan. L’arrêt conserve les déplacements déjà terminés.

Sous Windows, restaure le fichier depuis la **Corbeille** de l’Explorateur. Sous Ubuntu, utilise la **Corbeille** du gestionnaire de fichiers. L’espace occupé par l’original est libéré au vidage de la corbeille.

## Vérifications

Les essais synthétiques d’archivage vérifient l’absence de déplacement après remplacement de la source ou du MKV, le refus d’écraser un original apparu pendant la restauration et l’état obtenu après interruption. Sous Linux, la copie vérifiée puis le déplacement ont également été exercés entre deux volumes distincts.

- Exercer un lot mixte, plusieurs tailles par profil, la rotation, un ancien rapport et des MKV manquants ou modifiés. Vérifier les chiffres, le filtrage et la navigation au clavier du bilan et de l’historique.
- Archiver des fichiers d’essai, dont deux homonymes, sur le volume source et sur un autre volume. Vérifier les empreintes, le reçu et une restauration. Interrompre en cours de copie et remplacer un MKV avant la fin. Vérifier que les fichiers écartés restent à leur emplacement.
- Sur Windows 11 et Ubuntu Desktop, annuler une première confirmation, puis mettre une source synthétique vérifiée à la corbeille et la restaurer depuis le gestionnaire de fichiers. Dans un lot mixte, vérifier que les originaux associés aux refus restent présents. Si un support refuse la mise à la corbeille, contrôler que la source est conservée.
- Rejouer la suite Maven avec les intégrations média et AV1, puis la qualification des paquets Windows et Ubuntu. [Recette des installateurs](qualification.md)
