# Rapport anonymisé d’un lot Slimdeo

Dans le bilan actif ou un bilan ouvert depuis **Historique**, choisir **Actions → Exporter le rapport anonymisé…**. Le rapport JSON UTF-8 porte sur l’ensemble du lot, dans l’ordre du plan. Le sélecteur propose `slimdeo-rapport-lot.json`. Le volume de destination doit permettre la publication d’un fichier complet par lien physique, par exemple NTFS ou ext4. Une destination déjà occupée est préservée.

Chaque ligne contient un numéro local au rapport, son état enregistré, le code et l’étape du motif si disponibles, et ses réglages de conversion. Les mesures présentes comprennent le score VMAF intégral, le CRF, les tailles, le codec audio de sortie, les mesures du passage faible et de chrominance, et les temps des étapes. Un refus avant encodage comporte le code de refus et les caractéristiques disponibles de la source. Une ligne bloquée à l’aperçu conserve le motif de blocage. Les stades interrompus ou en attente restent identifiables dans le même lot.

Le moteur conserve une projection des caractéristiques à l’inspection de la source, avant la vérification qui peut prononcer un refus. Le rapport indique `CAPTURED_AT_PROCESSING` pour cette description. Un ancien lot peut obtenir `VERIFIED_REINSPECTION` lorsque Slimdeo peut relire un original avec l’identité et l’empreinte consignées pour la tentative. Si la preuve ou le média sont indisponibles, `UNAVAILABLE` accompagne les résultats et motifs conservés. Une fois la description capturée, elle reste disponible dans le lot archivé, même après déplacement ou suppression de l’original.

Le schéma `slimdeo-batch-diagnostic` sélectionne les propriétés techniques connues par champ. Il exclut les noms de fichiers, les chemins des sources et des destinations, les UUID locaux, les empreintes des médias, les horodatages absolus et les messages libres d’erreur. Les valeurs techniques textuelles inconnues sont écartées. La révision Git de Slimdeo, lorsqu’elle est fournie par le lanceur, relie le rapport au code du candidat.

**Inspecter une vidéo…** affiche les propriétés techniques de la source, notamment la cadence moyenne, le rapport de pixels, la colorimétrie, les profils et canaux audio et la matrice d’affichage. Le JSON ajoute les horloges, PTS de départ, durées et nombres d’images déclarés par piste lorsqu’ils sont disponibles. La valeur `duration_ts` provient de la déclaration de piste lue par ffprobe. Le profil de partage détaille jusqu’à 16 pistes et conserve le nombre déclaré. **Copier le rapport** copie la fiche individuelle visible, avec son nom de fichier. Pour partager un diagnostic de lot, utiliser l’action anonymisée du bilan.

Pour un MP4 HEVC à une piste `mett`, l’inspecteur identifie séparément le transfert du conteneur et celui du flux lorsque le conflit BT.709 / sRGB est établi. Le bilan explique le risque de variation de luminosité à la lecture. Le JSON associe le motif `UNSUPPORTED_SOURCE_MP4_TRANSFER_CONFLICT` aux champs techniques `container_color_transfer` et `bitstream_color_transfer` de `source.video` lorsque cette preuve est disponible.

La sonde ffprobe alimente la fiche individuelle et l’enregistrement du lot. `BatchRecorder` capture `MediaDiagnostic` en réutilisant la lecture de la source déjà effectuée pour le journal. `BatchDiagnosticReport` compose la projection partageable des lignes enregistrées. `LocalBatchStore` publie le JSON en réutilisant la même écriture atomique que le journal CSV.

## Recette

1. Convertir un lot contenant une sortie valide, une matrice refusée avant encodage, un conflit BT.709 / sRGB et une entrée bloquée dans l’aperçu. Vérifier les états, les codes et la présence de la description capturée avant le refus. Vérifier que le rapport distingue les deux transferts sans nommer le fichier.
2. Exporter le bilan actif, l’archiver, puis ouvrir le bilan dans **Historique** sans sélection de ligne. Comparer les rapports. Supprimer un original de test et confirmer que sa description capturée reste disponible.
3. Exercer un ancien lot avec une source vérifiable, puis une copie modifiée. Vérifier le statut de la description et la conservation du verdict d’origine.
4. Utiliser des noms et des chemins de test distinctifs, ainsi que des valeurs textuelles importées non reconnues. Vérifier que le JSON ne contient aucun de ces identifiants. Tester une destination occupée et un échec d’écriture.
5. À la taille minimale, parcourir au clavier les bilans et la fiche individuelle en français et dans une langue aux libellés longs. Vérifier la copie, le retour du focus, le choix du fichier et le retour d’état accessible. Exercer aussi un échec d’inspection et vérifier que la fiche copiée contient le motif localisé. Vérifier ensuite les paquets Windows et Ubuntu.

```bash
./mvnw -Dmedia.integration=true -Dav1.integration=true verify
```

Sous Linux avec Java 25 et ffprobe 8.1.4, le rejeu de trois lignes a produit une publication, un refus de matrice avant encodage et un blocage à l’aperçu. Les JSON actif et archivé sont identiques après déplacement des sources de test. L’essai par collision conserve le fichier existant. L’export de 10 240 lignes synthétiques, avec la description capturée, a généré 20,3 Mo en 2,55 s sur l’environnement de validation. Le contrôle a relu toutes les lignes et cherché les identifiants injectés. La copie de la fiche individuelle et le menu du bilan ont été exercés au clavier sous JavaFX en français et allemand. La recette graphique sur le poste Windows et la conversion de l’original signalé restent à effectuer.
