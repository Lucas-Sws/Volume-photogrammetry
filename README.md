# Scan3D Pro

Scanner 3D Android (ARCore Raw Depth, Kotlin, Compose, OpenGL ES 3.0) : nuage de points .ply binaire métrique (Z haut), visualiseur, galerie, export.

## Obtenir l'APK sans installer Android Studio
1. Créez un dépôt GitHub (privé ou public) et poussez ce dossier.
2. Onglet **Actions** > « Build APK » (se lance au push, ou « Run workflow »).
3. Téléchargez l'artefact **Scan3DPro-debug-apk** > `app-debug.apk`.
4. Transférez-le sur le téléphone et installez-le (autoriser les sources inconnues).

## Ou avec Android Studio
Ouvrir le dossier, laisser Gradle synchroniser, puis Build > Build APK(s) (ou Run sur un appareil branché).

## Test sur appareil
- Appareil compatible ARCore (liste Google), Services Google Play pour la RA installés.
- Scène texturée et éclairée, distance 0,5 à 4 m, déplacement lent. Attendre « Tracking 6DoF OK » avant d'enregistrer.
- Les scans sont dans `Android/data/com.scan3d.pro/files/scans/<id>/`.
