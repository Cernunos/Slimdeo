# Qualifier le maintien de l’ordinateur en activité

L’option **Garder l’ordinateur éveillé pendant le traitement** est désactivée par défaut. Slimdeo enregistre ce choix sur l’ordinateur. Au lancement d’une analyse, d’une conversion ou d’une reprise, Slimdeo demande au système de retarder la veille automatique pendant le traitement. **Ordinateur maintenu éveillé** indique que l’API système a accepté la demande. Si la demande est indisponible ou refusée, l’interface indique l’état et le traitement continue. Le système garde la maîtrise des réglages d’alimentation.

## Mécanismes de bureau

| Environnement ciblé | Demande et libération | Conditions d’application |
| --- | --- | --- |
| Windows 11 | Slimdeo s’inscrit aux notifications de veille et de réveil pour l’opération, puis ouvre la demande Win32 `PowerRequestSystemRequired`. Le premier signal de transition met fin à la demande et le statut devient **Maintien en activité indisponible. Le traitement continue.** La fin du travail libère les ressources restantes. | La demande vise la veille automatique liée à l’inactivité. La veille demandée, l’extinction de l’écran et les politiques du poste restent gérées par Windows. Sur batterie avec Modern Standby, Microsoft documente une expiration des demandes système cinq minutes après le délai de veille. Le statut suit les événements livrés par Windows. |
| Ubuntu 24.04 Desktop avec GNOME | Slimdeo utilise `org.gnome.SessionManager.Inhibit` avec `Idle` (8), sur une connexion privée au bus de la session. À la fin du traitement, il libère la demande et ferme la connexion. Le départ du client libère aussi la demande. | La demande retarde l’inactivité de la session GNOME. Elle peut aussi différer l’extinction et le verrouillage automatiques de l’écran. La mise en veille et le verrouillage demandés dans le bureau restent disponibles. Une session verrouillée manuellement peut suivre sa politique de veille habituelle. |

Sur Windows, le signal `PBT_APMSUSPEND` invalide la demande. `PBT_APMRESUMEAUTOMATIC` couvre le cas où Slimdeo reçoit uniquement le signal de réveil. Le signal `PBT_APMRESUMESUSPEND` indique la reprise de l’activité de l’utilisateur et laisse intacte toute nouvelle demande. La demande invalidée reste indisponible jusqu’à la fin de l’opération. Un nouveau lot ou la reprise explicite d’un lot peut obtenir une nouvelle demande si l’option est activée. Si l’inscription aux notifications échoue, l’opération se déroule avec le même statut indisponible et sans demande de maintien en activité.

[Microsoft · PowerSetRequest](https://learn.microsoft.com/fr-fr/windows/win32/api/winbase/nf-winbase-powersetrequest) · [Microsoft · Notifications de veille et réveil](https://learn.microsoft.com/fr-fr/windows/win32/api/powerbase/nf-powerbase-powerregistersuspendresumenotification) · [GNOME · SessionManager](https://gnome.pages.gitlab.gnome.org/gnome-session/re04.html) · [Ubuntu 24.04 · gnome-session-inhibit](https://manpages.ubuntu.com/manpages/noble/man1/gnome-session-inhibit.1.html)

Le périmètre Linux vise la session GNOME locale sous Wayland ou X11. Une session sans gestionnaire GNOME ou sans accès au bus de la session présente un état indisponible. La recette sur poste vérifie que les paramètres d’énergie et de sécurité de l’environnement retenu s’appliquent comme prévu.

## Contrôle du cycle de vie

Exercer ces cas avec un adaptateur contrôlé. Pour chaque ligne, relever les demandes ouvertes avant l’action, pendant le travail et après la transition. L’état d’interface doit refléter l’acceptation ou le refus de la demande réelle.

| Scénario | Avant | Pendant | Après |
| --- | --- | --- | --- |
| Première ouverture, préférence désactivée | Zéro demande | L’analyse ou la conversion s’exécute avec zéro demande | La préférence reste désactivée |
| Préférence activée, inventaire et aperçu | Zéro demande | Zéro demande pendant l’import et la préparation | Zéro demande avant le lancement |
| Analyse sur extraits ou conversion terminée | Zéro demande | Une demande acceptée lorsque l’adaptateur le permet | Demande libérée après le résultat et le nettoyage |
| Demande refusée ou API indisponible | Zéro demande | État indisponible, traitement poursuivi | Zéro demande |
| Signal de veille ou de réveil sous Windows | Demande acceptée et statut actif | L’ancienne demande se termine. L’état devient indisponible et le traitement continue. Un signal répété laisse cet état. | Zéro demande et aucune notification de cette opération ne modifie le statut de la suivante |
| Erreur ou arrêt immédiat | Zéro demande | Une demande pendant le traitement et sa fermeture | Zéro demande après le nettoyage |
| Arrêt après la vidéo en cours | Zéro demande | La demande couvre la vidéo en cours jusqu’à sa décision | Zéro demande une fois le lot en pause |
| Réouverture d’un lot en attente | Zéro demande | Zéro demande pendant le chargement du lot sauvegardé | Une nouvelle demande à la reprise effective si la préférence est activée |
| Nouveau lot juste après un arrêt | La demande précédente est libérée | Une nouvelle demande propre à l’opération | Zéro demande après sa fin |
| Fermeture et arrêt forcé | Zéro demande au repos | Demande propre au processus pendant le traitement | La demande disparaît après la fermeture normale ou la fin forcée du processus |

Ouvrir la fenêtre à 760 × 660 en français et dans une langue aux libellés longs. Utiliser uniquement le clavier pour atteindre l’option, démarrer et reprendre un lot. Vérifier le nom accessible, le focus et la lisibilité des états pendant et après l’action. Exécuter le contrôle des douze catalogues.

## Observation de l’API système

Sur Windows, relever `powercfg /requests` dans un terminal qui peut lire les demandes. Consigner la présence d’une demande **SYSTEM** correspondant à Slimdeo et à son motif pendant le traitement. Relever à nouveau l’état après la fin et après la fin forcée du seul processus de test. L’identification par le motif évite la confusion avec les demandes d’autres applications. Si l’observation est refusée par les droits du compte, consigner le résultat de l’API séparément. [Microsoft · Consultation des demandes](https://learn.microsoft.com/en-us/windows-hardware/design/device-experiences/powercfg-command-line-options#requests)

Les tests de régression font varier l’ordre du signal de transition et de l’arrêt de l’opération. Vérifier l’invalidation pendant le travail, la notification répétée ou reçue tardivement et l’isolation entre l’opération arrêtée et le prochain lancement. Un essai d’inscription ou un signal injecté vérifie l’API et le chemin de traitement utilisé. Les effets électriques et le statut au réveil réel se contrôlent sur poste.

Dans la session GNOME d’Ubuntu, observer `gnome-session-inhibit --list` aux mêmes moments. On peut aussi lister les inhibitions avec `GetInhibitors` sur `org.gnome.SessionManager`, puis lire `GetAppId`, `GetReason` et `GetFlags` sur chaque objet `org.gnome.SessionManager.Inhibitor`. La demande de Slimdeo porte uniquement `Idle` (8). Relever la disparition de son objet à l’arrêt normal et à la fin forcée. [GNOME · Observations sur le bus](https://gnome.pages.gitlab.gnome.org/gnome-session/re06.html) · [Ubuntu 24.04 · Commande de consultation](https://manpages.ubuntu.com/manpages/noble/man1/gnome-session-inhibit.1.html)

## Veille observée sur un poste

Exécuter la [recette sur poste](recette-veille-poste.md) avec les paquets exacts. Elle couvre le même délai d’inactivité avec et sans maintien en activité, la veille demandée, le verrouillage GNOME, la fin de la demande à l’arrêt et la reprise avec les réglages et l’ordre approuvés.

## Résultats de qualification du lot 13B

| Niveau de preuve | Parcours exécuté | Résultat et périmètre |
| --- | --- | --- |
| Interface et douze langues | Fenêtre JavaFX sous Linux avec Xvfb à 760 × 660, vérifiée dans chacune des douze langues. | Option activable avec Tab et Espace, focus restauré après l’enregistrement, nom et aide accessibles dans JavaFX et aide GNOME visible avant le choix. Les commandes étaient dans la fenêtre. Aucune demande avant le début d’un traitement. `DesktopLanguagesTest` a contrôlé la parité des clés. |
| Tests ciblés avec adaptateur contrôlé | 69 tests Maven réussis, dont `KeepAwakeTest`, `DurableAv1BatchTest` et `LocalSleepPreferenceTest`. | Les tests couvrent le refus, l’exception de traitement, l’interruption, la libération entre deux opérations et la préférence locale. Lors de l’arrêt différé, une demande reste ouverte jusqu’à la fin de la vidéo en cours. Le compteur revient à zéro en pause et reste à zéro à la réouverture. La reprise redemande une protection temporaire et traite les lignes restantes dans l’ordre approuvé `[2, 1]`. |
| Cycle de vie à la reprise avec adaptateur contrôlé | Demande acceptée en français, demande indisponible en allemand et option désactivée en polonais. | Aucune demande à la restauration. À la reprise, demandes ouvertes `0 → 1 → 0` dans le premier cas, une tentative avec zéro demande ouverte dans le deuxième et aucun appel dans le troisième. Le lot suit son cours dans les trois cas et son état reste lisible. |
| Reprise et conversion réelles avec FFmpeg | Trois exécutions depuis le lot approuvé, avec une cible de 97 points et l’ordre `[1, 0]`. | Sorties vérifiées à 98,014819 points VMAF sur vidéo entière. Taille de la sortie 736 001 octets pour 4 340 274 octets à l’origine, soit 83,04 % de réduction par exécution. Empreintes SHA‑256 des deux originaux et de la destination déjà occupée identiques avant et après. |
| Transitions de veille sur poste | À exécuter sur Windows 11 et Ubuntu 24.04 Desktop avec les paquets contenant le lot 13B. | L’essai couvre la veille automatique, la veille demandée et le retour à la politique du poste. Sous GNOME, il couvre aussi le verrouillage manuel. |

La recette avec Xvfb a exercé Java 25.0.5.1+2, JavaFX 25.0.2 et le couple FFmpeg/ffprobe `n8.1.4-18-g22b33bc196-20261210`. Le contrôle d’accessibilité porte sur le clavier et les noms et états JavaFX. Le comportement avec un lecteur d’écran reste à qualifier sur poste.

Sur Debian, l’adaptateur natif a retourné l’état indisponible avec un bus de session absent, puis avec une adresse de bus inaccessible. Le conteneur a refusé la création du socket `AF_UNIX` au démarrage de `dbus-run-session`. Le test `LinuxSleepInhibitorTest` est prévu pour un vrai bus de session et un service GNOME contrôlé. Il vérifie le drapeau `Idle`, la libération normale et après arrêt forcé, le refus et l’absence de réponse. La recette sur GNOME Desktop relève la demande dans le gestionnaire réel.

## Reproduction du défaut de réveil

Le scénario contrôlé a rejoué l’ancienne interface à 760 × 660 sous Debian avec Xvfb. Le lanceur de recette a utilisé le JAR, JavaFX et FFmpeg du `.deb` 0.1.7 de la PR #28, de SHA-256 `08edb84fb4708525bee1289528dc13da25301003fc0479131af969ee4d1a7960`. Après révocation simulée de la demande, le nombre de demandes détenues est passé de 1 à 0. **Ordinateur maintenu éveillé** restait pourtant affiché 250 ms après la révocation, pendant le traitement. [Paquets exacts de la PR #28](https://github.com/Cernunos/Slimdeo/pull/28)

Le traitement de référence a fini dans l’ordre approuvé `[1, 0]`. La sortie publiée mesure 98,068561 points VMAF sur vidéo entière pour une cible de 97. Sa taille passe de 4 340 274 à 694 429 octets. Les empreintes des originaux et de la destination occupée sont restées identiques. Cette reproduction couvre le statut et la poursuite du traitement avec un adaptateur contrôlé. La transition physique Windows et l’installation graphique Ubuntu restent à observer selon la [recette sur poste](recette-veille-poste.md).
