# Prompt du prochain lot Slimdeo

Travaille sur **`Cernunos/Slimdeo`**. Lis `AGENTS.md`, `docs/architecture.md`, `docs/modele-metier.md`, `docs/feuille-de-route.md` et `docs/qualification-av1-amf-windows.md`. Applique la [qualification pour la diffusion publique](feuille-de-route.md#qualification-pour-la-diffusion-publique).

## Point de départ vérifié

Le banc AMD AMF part de `631dbf2bebfad770ba5c51e611942ab29c0f4c3e`, révision de `main` après fusion de la PR #61. Vérifie la tête et l'intégration de la PR de qualification AMD, ses campagnes natives et les recettes des paquets. Si la PR est ouverte, complète d'abord les preuves dans cette PR.

## Résultat attendu

**Clore la première qualification matérielle de Slimdeo sur la Radeon RX 7900 XTX sous Windows.** Le banc expérimental réutilise la recherche et la validation de production. Les replis CPU et les scénarios d'indisponibilité sont mesurés. Une carte physique et un rapport local anonymisé sont nécessaires pour statuer sur le gain réel.

## Critères d'acceptation

1. Obtiens le `summary.json` issu de `tools/av1-hardware-benchmark/run-windows.ps1`. Vérifie la révision du moteur, les versions des outils, l'adaptateur DXGI sélectionné, le modèle, le pilote et les preuves 720p et 1080p. Un résultat CPU de repli ou une sonde refusée motive une reprise de la qualification dans le même lot.
2. Sur les mêmes vidéos SDR 4:2:0, mène au moins trois passages alternés CPU et AMF, avec des prises distinctes et des durées représentatives, des scènes différentes et des fichiers déjà compacts. Analyse le temps total du lot et par étape, les transferts RAM–GPU, les VMAF intégraux, les contrôles chromatiques, les octets et les refus. Distingue clairement la détection, les preuves préalables et les temps récurrents. Si les deux sondes sont admissibles mais les résultats des films insuffisants, expérimente les grilles Q-index et presets AMF en gardant la cible et les invariants. Utilise des groupes séparés pour calibrer et valider.
3. Vérifie la sûreté des replis après indisponibilité, changement de pilote, autre GPU ou annulation. Aucun original, aucune destination existante et aucune preuve ne doivent être altérés. Le 4:2:2 10 bits conserve sa recette libaom. N'étends les profils 4K, 10 bits ou HDR que sur des preuves distinctes. Le décodage reste une expérience propre.
4. Si le gain est établi, compare les compromis réels de vitesse et de taille et soumets la décision d'activation avec les conditions de diffusion, y compris la provenance, les licences et le packaging des outils. Toute mise en œuvre produit doit respecter les frontières adaptateur natif / choix de recette / décision de publication, les tests ArchUnit, les parcours utilisateur et les critères de publication. Lance les intégrations média/AV1 et qualifie les installateurs exacts. Si les preuves sont insuffisantes, garde le banc et rédige une reprise centrée sur la preuve manquante.
5. Sur décision documentée, prépare ensuite le même protocole sous Ubuntu avec AMD VA-API ou sur NVIDIA NVENC selon l'accès à une carte représentative. Ne multiplie pas les PR de qualification simultanées. Livre une seule PR, mise à jour de la feuille de route et résultats anonymisés.

## Passation à appliquer à chaque lot

À la fin du lot, vérifie `main`, la PR active, sa révision, la feuille de route et les preuves réellement obtenues. Mets la feuille de route à jour et justifie le choix du prochain lot par un besoin utilisateur, ses dépendances et les résultats observés. Si une preuve indispensable manque, prépare un prompt de reprise du même lot. Rédige dans `docs/prompt-prochain-lot.md` un prompt autonome prêt à copier avec le dépôt, la révision de départ vérifiée, le but, le parcours, le périmètre, les invariants, les cas limites, les mesures, les critères d’acceptation et les livrables. Applique la qualification publique au changement demandé. Précise les profils média, les preuves indépendantes et les plateformes réellement testées, ainsi que le parcours CPU et les replis si l’accélération est concernée. Distingue les faits qualifiés, les limites et les actions qui relèvent d’Alexandre. Termine le nouveau prompt en recopiant mot pour mot cette section de passation. Clôture le lot courant avec ses preuves et ce prompt. Engage le lot suivant à la demande d’Alexandre.
