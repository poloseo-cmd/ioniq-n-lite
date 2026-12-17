# IONIQ N Lite

Son moteur « N » en temps réel pour IONIQ électrique, sur Android et Android Auto.

L'appli lit la pédale, le régime et la vitesse sur la prise OBD2 (adaptateur Bluetooth BLE, testé avec un Veepeak) et joue un son de moteur thermique qui suit ta conduite : passages de rapports, pops, immersion 3D, grave 4D et à-coup au passage.

## Ce qu'elle fait

- **Un seul bouton** sur le téléphone : connexion OBD2 et démarrage du son, avec le compte-tours.
- **Lecteur Android Auto** : Lecture / Pause et volume. Lecture fait passer la voiture sur le son de l'appli, sans lancer de musique avant.
- **Boîte Sport** uniquement, pas de boîte manuelle.
- **Décalage automatique** : au démarrage, l'appli mesure la réponse de l'OBD2 et le retard de la sortie audio, puis compense.
- Pause, déconnexion de l'OBD2 ou téléphone débranché : tout le son s'arrête, 4D comprise.

## Installation

1. Installe l'APK sur le téléphone.
2. Dans Android Auto, active les sources inconnues (paramètres développeur d'Android Auto) si l'appli n'apparaît pas.
3. Branche l'adaptateur OBD2, mets le contact, puis appuie sur **Lecture** dans IONIQ N Lite sur l'écran de la voiture.

## Compilation

Le projet se compile avec GitHub Actions (Gradle 8.9, JDK 17) à chaque envoi sur `main` ; l'APK non signé est publié sur la branche `builds`.

La page de l'appli est livrée chiffrée (`app/src/main/assets/n.bin`). Une partie de la clé n'est pas dans le code : elle est fournie au moment de la compilation par le secret GitHub `NLITE_KEY`. Sans ce secret, l'appli se compile mais n'affiche rien.

## Auteur

[@polo_seo](https://github.com/poloseo-cmd) — contact dans l'appli (bouton **i**).

Projet personnel, sans lien avec Hyundai. « IONIQ » est une marque de Hyundai Motor Company.
