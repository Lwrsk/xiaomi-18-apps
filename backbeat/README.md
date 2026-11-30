# Backbeat — ta musique au dos

App Android perso pour le **Xiaomi 18 Pro Max** : un lecteur sobre sur l'écran arrière qui pilote **n'importe quelle lecture en cours** (Brave/YouTube, Spotify, VLC, Netflix…).

- **3 styles au choix dans l'app** (Apparence) : **Aura** (le fond prend la couleur de la pochette, commandes dans une barre en verre dépoli), **Graphite** (noir et blanc, minimal), **Chrono** (lunettes graduées autour des objectifs, chiffres fins, comme une montre). Maquettes : [canevas Backbeat](https://claude.ai/artifact/Uiu6Jz2UJ1FYEWutwd1gpJ).
- **Couleur** : **Auto** prend la couleur dominante de la pochette ou de la miniature de la vidéo, ou une couleur fixe (ambre, rouge, bleu, vert, champagne, argent). Le changement s'applique tout de suite, au dos comme dans l'aperçu.
- **Anneau du haut = durée** : il entoure l'objectif du haut et se remplit au fil du morceau. Fais-le glisser au doigt pour avancer ou reculer.
- **Anneau du bas = volume** : une molette autour de l'objectif du bas. Fais-la tourner au doigt, avec un petit retour haptique à chaque cran.
- **Boutons** : précédent / lecture / suivant. Quand l'app ne gère pas « suivant » (souvent le cas d'une vidéo seule dans Brave), ils deviennent **−10 / +10 s**. Glisser ← → fait aussi ±10 s. **Appui long : fermer** (l'écran Xiaomi revient).

L'interface suit le style des réglages HyperOS (mode clair et sombre) et la langue du téléphone (anglais ou français).

Pas de permission internet. L'app lit seulement les sessions média déjà visibles dans le volet de notifications.

## Pourquoi Shizuku

Les GenAI Apps de Xiaomi n'ont accès à aucune autre app, et HyperOS n'autorise pas les applis normales à s'afficher au dos. La méthode utilisée vient du projet libre [Mi Back Screen](https://github.com/totallynotkasai/mi-back-screen) (MIT, testé sur le 17 Pro Max) : une balise Xiaomi `miui.rear.policy` dans le manifeste, puis quelques commandes `am` lancées avec les droits ADB via [Shizuku](https://shizuku.rikka.app/). Pas besoin de root ni de débloquer le bootloader.

> ⚠️ Pas encore testé sur un 18 Pro Max. Si ça coince, utilise **Dépannage → Copier le diagnostic** dans l'app et envoie-le-moi.

## 1. Récupérer l'APK

**Le plus simple** : depuis le téléphone, télécharge
[Backbeat.apk](https://github.com/Lwrsk/xiaomi-18-apps/releases/download/backbeat-latest/Backbeat.apk).
GitHub Actions le recompile à chaque push sur `main` (workflow `.github/workflows/backbeat.yml`). Les versions sont signées avec la même clé d'une compilation à l'autre, donc une nouvelle version s'installe par-dessus l'ancienne sans perdre les autorisations.

**Ou avec Android Studio (Windows)**
1. Ouvre le dossier `backbeat` dans Android Studio et laisse Gradle se synchroniser.
2. Menu **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
3. L'APK se trouve dans `app/build/outputs/apk/debug/app-debug.apk` (signé avec ta propre clé de debug : désinstalle la version GitHub avant de l'installer).

## 2. Installer et régler le téléphone

1. Installe l'APK (autorise l'installation depuis ton navigateur ou ton gestionnaire de fichiers).
2. Installe **Shizuku** (Play Store), puis démarre-le via **Débogage sans fil** en suivant ses instructions (Options pour les développeurs activées, Wi-Fi requis). Il faudra le relancer après chaque redémarrage du téléphone.
3. Ouvre **Backbeat** :
   - **Configuration → Shizuku** (accepte la demande de Shizuku) ;
   - **Configuration → Accès aux notifications** : avec Shizuku prêt, un tap suffit. Sans Shizuku, Android peut griser l'option pour une app installée à la main : *Infos de l'appli → ⋮ → Autoriser les paramètres restreints*.
4. Dans Brave, active la **lecture en arrière-plan**, sinon la vidéo se coupe quand tu changes d'app ou que l'écran s'éteint.
5. Lance une vidéo ou une musique, puis **Afficher au dos**.

## Options

- **Garder le dos allumé 5 min** : allonge le délai d'extinction de l'écran arrière tant que le lecteur y est, et le remet à sa valeur d'origine quand il en sort.
- **Empêcher l'écran Xiaomi de reprendre la main** : si l'écran Xiaomi est juste sous le lecteur, HyperOS retire le lecteur dès que le dos s'assombrit. L'app redémarre alors une fois l'appli du dos de Xiaomi, qui revient sans son écran (même astuce que Mi Back Screen).
- **Configuration → Écran arrière** : choisir l'écran à la main s'il n'est pas détecté (voir la liste dans Dépannage → Diagnostic).
- **Ramener** : ferme le lecteur et remet l'écran Xiaomi.

## Bon à savoir

- Un écran arrière éteint ne réagit pas au toucher : touche-le deux fois pour le rallumer.
- Téléphone verrouillé : HyperOS n'accepte que ses propres applis au dos. L'app ouvre donc le lecteur (invisible) sur l'écran principal, puis le déplace au dos.
- Le visualiseur est animé à partir de l'état de lecture, pas du vrai signal audio (ça demanderait l'accès au micro).

## Structure

| Fichier | Rôle |
| --- | --- |
| `MediaHub.kt` | suit les sessions média et envoie les commandes |
| `NeonPlayerView.kt` | tout le dessin néon et les gestes |
| `RearActivity.kt` | le lecteur au dos (et son déplacement) |
| `RearLauncher.kt` | « Afficher au dos » / « Ramener » |
| `HyperSwitch.kt` | interrupteur au style HyperOS |
| `Shell.kt` | commandes Shizuku (`am start --display`, `am display move-stack`…) |
| `RearDisplays.kt` | détection de l'écran arrière |
| `MainActivity.kt` | écran de réglage façon HyperOS (clair/sombre), aperçu, diagnostic |
