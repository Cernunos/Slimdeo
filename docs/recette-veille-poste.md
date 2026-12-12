# Observer la veille sur un poste

Cette recette complète les [tests de cycle de vie et d’API](qualification-maintien-activite.md) par l’observation des transitions d’alimentation sur **Windows 11 x64** et **Ubuntu 24.04 Desktop avec GNOME**. Inscrire dans le relevé l’artefact exact, sa version, sa provenance, son empreinte lorsqu’il est téléchargeable, le système et sa version, ainsi que l’alimentation secteur ou batterie. Sous Ubuntu, préciser la session Wayland ou X11. Sous Windows, distinguer la veille S3 et Modern Standby à partir de `powercfg /a`.

## Choisir et installer le paquet

1. Utiliser le candidat contenant le correctif Windows pour les vérifications de sortie du lot. Pour reproduire le défaut, utiliser l’EXE précédent de la PR #28. Les deux candidats portent la version 0.1.7. Relever le canal, le commit, le SHA-256 et l’état de signature de chaque paquet pour les identifier. La bêta publique 0.1.6 précède le maintien en activité. [Matrice des paquets](qualification-distribution.md) · [Candidats exacts de la PR #28](https://github.com/Cernunos/Slimdeo/pull/28)
2. Sous Windows 11 x64, exécuter l’installateur avec un compte standard et ouvrir Slimdeo depuis **Démarrer**. Si la fiche Store est accessible sans compte, relever son éditeur et sa région. L’installation Store constitue un parcours distinct. [Distribution Windows](distribution-windows.md)
3. Sous Ubuntu 24.04 Desktop, ouvrir le `.deb` depuis **Fichiers** avec **Centre d’applications**, choisir **Installer**, puis lancer **Slimdeo** depuis le menu GNOME. Relever la version du Centre d’applications et tout blocage. Si l’installation se fait finalement par APT, consigner le résultat de ce parcours séparément. [Distribution Linux](distribution-linux.md)
4. Après installation, vérifier la langue du système et faire au moins une conversion avec le réseau coupé et sans Java ni FFmpeg externes disponibles. Vérifier la mise à niveau depuis la dernière bêta publique et le retrait du paquet sur un profil d’essai selon la [recette avant distribution](qualification.md#recette-avant-distribution).

## Préparer le lot et le poste

1. Utiliser des médias d’essai sur un disque local et un état Slimdeo dédié. Préparer au moins deux lignes traitables et un fichier témoin. Après une pause, placer le témoin à la destination d’une ligne encore en attente, libre lors de l’approbation. Noter la cible VMAF, les modes audio, les destinations et l’ordre approuvés. Calculer le SHA-256 de chaque original et du fichier témoin.
2. Noter le délai de veille automatique **T** du profil actif et celui de l’extinction ou du verrouillage de l’écran. Relever les éventuelles politiques du poste et les autres demandes de maintien en activité. Sur un poste dédié, si nécessaire, raccourcir temporairement le délai de veille puis restaurer la valeur initiale après la recette.
3. Chronométrer un passage préparatoire avec une copie du lot. Choisir un média dont le traitement dure au moins deux fois **T**, et plus de **T + 30 s**, sur ce poste. Réutiliser la même entrée et les mêmes réglages pour les deux fenêtres d’observation. Préparer des destinations libres distinctes pour les deux passages. Relever les heures avec une deuxième horloge ou un relevé en arrière-plan pour éviter de réinitialiser le délai d’inactivité en touchant clavier ou souris.

## Relever les demandes et les transitions

Sous **Windows**, les commandes suivantes sont à exécuter dans PowerShell. Démarrer le relevé avant le scénario. La lecture des demandes et la production des rapports d’alimentation peuvent nécessiter un terminal administrateur. [Options de ligne de commande Powercfg](https://learn.microsoft.com/fr-fr/windows-hardware/design/device-experiences/powercfg-command-line-options)

```powershell
$debut = Get-Date
powercfg /a
powercfg /query SCHEME_CURRENT SUB_SLEEP
powercfg /requests
# Après réveil ou à la fin de la fenêtre d’observation
Get-WinEvent -FilterHashtable @{
    LogName = 'System'
    StartTime = $debut
    ProviderName = 'Microsoft-Windows-Kernel-Power', 'Microsoft-Windows-Power-Troubleshooter'
} | Select-Object TimeCreated, ProviderName, Id, Message | Format-List
```

Filtrer le relevé `powercfg /requests` sur la demande **SYSTEM** et le motif Slimdeo. Relever l’entrée en veille et la sortie dans les événements. Si la machine utilise Modern Standby, compléter au besoin avec `powercfg /sleepstudy /duration 1`. Une extinction de l’écran peut faire partie de ce cycle. Relever la phase de veille elle-même dans le rapport. [SleepStudy](https://learn.microsoft.com/windows-hardware/design/device-experiences/modern-standby-sleepstudy)

Dans la session **GNOME** d’Ubuntu, relever les valeurs dans **Paramètres → Énergie** puis utiliser le terminal ouvert dans cette même session. La saisie de l’heure de début se fait avant le scénario. [Manuel Ubuntu de gnome-session-inhibit](https://manpages.ubuntu.com/manpages/noble/man1/gnome-session-inhibit.1.html) · [Manuel de journalctl](https://www.freedesktop.org/software/systemd/man/254/journalctl.html)

```bash
debut=$(date --iso-8601=seconds)
printf '%s\n' "$XDG_SESSION_TYPE"
gnome-session-inhibit --list
# Après réveil ou à la fin de la fenêtre d’observation
journalctl -b --since "$debut" --utc -u systemd-logind.service -u systemd-suspend.service
journalctl -b -k --since "$debut" --utc
```

Identifier la demande `idle` par le motif Slimdeo. Dans les journaux, relever l’entrée et la sortie de suspension si elles apparaissent. Noter séparément une extinction ou un verrouillage de l’écran. Garder les extraits correspondant à la plage d’essai.

Pour enregistrer les demandes pendant la fenêtre d’inactivité, démarrer ce relevé avant le lot dans un deuxième terminal. Arrêter le relevé avec **Ctrl+C** après la dernière observation et refaire le contrôle option désactivée avec ce même terminal ouvert.

```powershell
& {
    while ($true) {
        Get-Date -Format o
        powercfg /requests
        Start-Sleep -Seconds 15
    }
} | Out-File -LiteralPath veille-demandes.txt
```

```bash
while :; do
    date --iso-8601=seconds
    gnome-session-inhibit --list
    sleep 15
done > veille-demandes.txt
```

## Scénarios et décision

| Essai | Observations à consigner | Critère |
| --- | --- | --- |
| Repos puis lot avec l’option désactivée | Dernière interaction, état de la demande, entrée et sortie de veille. | Aucune demande Slimdeo. Le poste suit le délai **T**. Si le contrôle ne déclenche pas la veille, documenter sa cause ou marquer la comparaison automatique non concluante. |
| Même lot avec l’option activée | État affiché et demande native pendant le traitement. Entre la dernière interaction et **T + 30 s**, état de l’écran et entrées de veille. | Le poste reste éveillé sur cet intervalle si la demande a été acceptée et que la politique d’alimentation l’autorise. Sur batterie avec Modern Standby, consigner séparément l’expiration prévue par Windows. |
| Veille demandée puis réveil | Demande native avant la veille et au réveil pendant le même traitement, état affiché et progression. Si le traitement s’est arrêté, noter l’heure et le motif disponibles. | Le menu système permet la veille. Sous Windows, après le réveil, la demande Slimdeo est absente et le traitement se poursuit avec le statut **Maintien en activité indisponible. Le traitement continue.** [PowerSetRequest](https://learn.microsoft.com/fr-fr/windows/win32/api/winbase/nf-winbase-powersetrequest) |
| Verrouillage manuel GNOME | Verrouillage, durée jusqu’à la veille éventuelle, état de la demande après déverrouillage. | Le verrouillage manuel reste disponible. Identifier séparément son effet sur la veille automatique du poste. |
| Arrêt immédiat, fin de la vidéo suivie d’une pause, fermeture normale ou fin forcée | Demande au démarrage puis après chaque arrêt, statut de la ligne interrompue, entrées de veille quand l’inactivité atteint à nouveau **T**. Pour la fin forcée, relever et terminer uniquement le processus de la session d’essai. | La demande disparaît. L’arrêt différé attend la décision pour la ligne en cours. Les lignes restantes restent récupérables, et le poste retrouve sa politique de veille. |
| Réouverture et reprise | Demande avant reprise et après démarrage, ordre, réglages, destinations, bilan et empreintes. | Aucune demande à la seule réouverture. Slimdeo demande le maintien en activité à la reprise si l’option est activée. L’état affiché reflète la réponse du système. Les sorties publiées atteignent la cible VMAF sur vidéo entière et gagnent de la place. Les empreintes des originaux, sorties déjà publiées et destinations occupées sont identiques. |

### Rejouer la veille manuelle sous Windows

Pendant une conversion longue, vérifier qu’une demande **SYSTEM** Slimdeo est présente et que le maintien en activité est affiché. Noter la vidéo, la phase et la progression. Utiliser **Démarrer → Marche/Arrêt → Mettre en veille**. Après le réveil, relever la première réponse de `powercfg /requests`, l’état affiché et la progression de la même vidéo. Vérifier dans le journal système que le poste est bien entré en veille. Sur le candidat précédent, rechercher une demande absente alors que le statut de maintien reste actif. Refaire le scénario avec le candidat corrigé à partir du même média et des mêmes réglages sur une autre sortie. Le statut devient indisponible pour le traitement en cours. Observer ensuite l’arrêt et le lancement d’un nouveau lot pour vérifier qu’une nouvelle demande peut être obtenue avec l’option activée.

## Consigner les résultats

Pour chaque observation, renseigner l’heure et le fuseau, le paquet, le scénario, la phase (avant, pendant, après), la demande système, l’état affiché, la progression et l’événement de veille ou de verrouillage. Reporter le verdict et les mesures de reprise avec les empreintes après l’essai. Calculer les empreintes avec `Get-FileHash -LiteralPath <fichier> -Algorithm SHA256` sous Windows ou `sha256sum -- <fichier>` sous Ubuntu.

Une simulation établit la transition du statut. Un test natif peut vérifier l’inscription aux notifications et la demande système. Pour valider la veille et le réveil du poste cible, relever la transition dans le journal système ou un rapport d’alimentation. Si la trace ou le poste manque, consigner le scénario restant et son critère dans le relevé.
