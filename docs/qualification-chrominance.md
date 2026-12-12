# Qualification du contrôle des couleurs

## Règle de publication

Slimdeo compare les deux plans de chrominance décodés, Cb et Cr, après validation du format natif et de la chronologie. Il calcule leur PSNR en décibels pour chaque paire d’images. FFmpeg effectue ce calcul dans la passe VMAF intégrale, à partir de la même référence. Si l’utilisateur choisit une LUT, la référence reçoit la même transformation avant la comparaison.

Le garde-fou refuse un minimum strictement inférieur à **20 dB** sur l’un des deux plans, même sur une seule image. À cette échelle, 20 dB correspond à un écart quadratique d’environ un dixième de l’amplitude numérique du plan. Ce seuil vise des altérations fortes. Il complète le contrôle des informations de couleur, l’objectif VMAF et l’exigence d’une sortie plus petite.

Le nombre d’images attendu provient de l’alignement validé par le vérificateur. Le VMAF et la chrominance doivent chacun couvrir ce nombre exact. Une mesure chromatique absente ou incomplète bloque la publication. Le résultat affiche le motif, le nombre d’images comparées, le minimum de chaque plan et le seuil utilisé quand ces mesures sont disponibles.

## Protocole du lot 11A

Outils utilisés sous Linux. FFmpeg `n8.1.4-18-g22b33bc196` épinglé par la CI, libvmaf avec le modèle `vmaf_v0.6.1` et la fonction `psnr`. Comparer les images décodées par indice avec `n_subsample=1`, `shortest=1` et `repeatlast=0`. La recette vérifie aussi la séquence des indices et l’empreinte des fichiers source.

- **Calibrage.** `testsrc2`, `testsrc` et un dégradé à trois couleurs avec la graine 352. Les mires font 320 × 180 pixels, à 25 images/s sur 100 images. Références FFV1, BT.709, 4:2:0 en 8 et 10 bits et 4:2:2 en 10 bits. Les échantillons de `testsrc2` couvrent aussi la pleine plage. Encoder avec SVT-AV1 preset 8 pour le 4:2:0 et libaom pour le 4:2:2. Essais au CRF 38, 32, 26, 20, 14, 8 et 6. Les cinq premiers correspondent à la grille de l’application.
- **Défauts injectés.** Neutraliser Cb et Cr sur toute la mire ou sur 1, 10 et 25 images. Échanger les deux plans, diviser la saturation par deux, neutraliser une petite zone ou flouter la luminance seule. Garder les tags couleur de la référence et mesurer tous les candidats.
- **Validation séparée.** Figer le seuil avant les essais sur les mires de Mandelbrot, les barres et l’arc-en-ciel en mouvement, puis sur l’extrait filmé `Elephant.webm` d’OJjnr. Ajouter une recette caméra 4:2:2 avec LUT et une mire 3840 × 2160 à 50 images/s où le bruit chromatique varie dans le temps. [Provenance du média filmé](recette-video-filmee.md)

| Jeu | Encodages AV1 usuels | Candidats plus petits à 95 / 97 / 99 VMAF | Refus chromatiques parmi ces candidats |
| --- | ---: | ---: | ---: |
| Calibrage, trois mires, 12 variantes | 84 | 68 / 63 / 37 | 0 |
| Validation, trois autres mires et un extrait filmé, 15 variantes | 105 | 88 / 66 / 17 | 0 |
| UHD bruitée à 50 images/s, trois formats | 9 | 6 / 3 / 0 | 0 |

Les encodages comprennent plusieurs réglages pour chaque référence. Dans la grille courante de Slimdeo, la validation indépendante compte 58, 38 et 5 candidats plus petits aux trois cibles. Le minimum relevé parmi les encodages usuels admissibles à 95 atteint 34,68 dB en calibrage et 40,37 dB en validation. Dans les 15 variantes de validation, le seuil détecte les 15 échanges de plans et 12 neutralisations sur 15, que la neutralisation couvre une seule image, 10 ou 25 images, ou la vidéo entière.

La recette bruitée UHD couvre huit images et son minimum est de 36,73 dB. Le nouveau vérificateur a également été exécuté avec le FFmpeg embarqué dans le `.deb` de la bêta 0.1.6, dont l’empreinte de distribution a été vérifiée. Sur le profil caméra 4:2:2 avec LUT, un candidat normal passe à 99,05 VMAF et le candidat qui perd ses couleurs sur une image est refusé malgré 99,04 VMAF. Les empreintes de l’original et de la LUT concordent.

## Régression et limites

`VmafChromaTest` passe par le vérificateur réel avec deux candidats AV1 désaturés en 4:2:0 8 bits et en 4:2:2 10 bits. Le VMAF de chacun est supérieur à 99,94 sur 50 images. Les candidats sont plus petits et conservent leurs tags BT.709. Le contrôle des couleurs refuse les deux et les originaux conservent leurs octets. Les tests de politique exercent aussi une image manquante ou en trop, une mesure chromatique absente et un score juste sous la limite sur chacun des plans.

Les contrôles sont indépendants. Une modification assez peu saturée, une petite zone ou un changement de luminance peut passer le garde-fou chromatique. Le diagnostic de passage faible continue de s’afficher. Un seuil d’acceptation fondé sur cette fenêtre et le mode « Sans perte vérifié » demandent leurs propres recettes. Ce corpus de clips courts devra être étendu aux rushs longs et aux conditions d’usage réelles.

Les résultats historiques restent lisibles. Un résultat antérieur au garde-fou ne comporte pas de preuve de chrominance. Le journal conserve les comptes et les minima des nouveaux essais dans l’état local. La vue de réglages observés sépare les groupes selon la politique utilisée. Le CSV technique conserve ses colonnes et indique le motif des nouveaux refus dans `outcome_code`.
