# Phoenix Remote

**Une télécommande pour les contrôler tous.**

Phoenix Remote est une télécommande Android TV pour téléphone Android,
née d'un besoin simple : piloter sa box Android TV quand la
télécommande physique a disparu, sans jamais avoir à retaper un code
d'appairage.

## Ce qu'elle fait

- **Découverte automatique** des box Android TV / Google TV sur le
  réseau local (mDNS `_androidtvremote2._tcp`), ou saisie manuelle de
  l'adresse IP.
- **Appairage une seule fois** : la box affiche un code à 6
  caractères, vous le tapez dans le téléphone, rien à valider sur la
  box. L'identité du profil est ensuite conservée de façon protégée
  (AndroidKeyStore, chiffrement AES-256-GCM) et le certificat de la
  box est épinglé : les reconnexions suivantes se font sans code.
- **Reconnexion automatique** quand vous revenez dans l'application,
  avec les touches visibles et utilisables immédiatement ; les
  premières touches sont mises en file bornée pendant la reconnexion
  et envoyées une seule fois.
- **Touches réelles** du protocole Android TV Remote v2 : D-pad, OK,
  Retour, Accueil, Menu, volume, veille, chiffres et raccourcis.
- **Journal de diagnostic expurgé** : utile pour comprendre un échec
  d'appairage ou de liaison, sans jamais contenir de code, de clé ni
  de secret.
- **Oubli d'appairage explicite** seulement, avec confirmation :
  rien n'efface l'identité appairée en silence.

L'implémentation du protocole est originale, sans bibliothèque
externe : codec protobuf filaire minimal, appairage « polo » (port
6467), contrôle (port 6466), variantes TLS bornées et journalisées
pour les box anciennes. Voir [`android/README.md`](android/README.md)
pour l'architecture détaillée.

## État du projet

Version actuelle : **0.1.3**. L'appairage permanent a été prouvé
sur une vraie box en 0.1.2 ; la 0.1.3, qui corrige l'envoi des
touches (écrivain de contrôle dédié hors thread d'interface), a été
validée en usage réel pour la télécommande et la reconnexion
automatique après passage en arrière-plan ou dans une autre
application.

Limites connues : un seul profil de box, pas
encore de service d'arrière-plan permanent, clavier et voix pas
encore actifs.

## Compiler

Prérequis : JDK 17 et Android SDK (compileSdk 35, minSdk 26).

Le dépôt ne contient aucun binaire : le logo et les icônes validés
sont stockés en texte base64 (`android/app/src/main/logo-b64/`) et
reconstruits automatiquement à la compilation, et le wrapper
Gradle se reconstruit une fois après un clone frais.

```bash
cd android
./reconstruire-wrapper.sh   # une seule fois, clone frais
./gradlew :app:assembleRelease
./gradlew :app:testReleaseUnitTest
```

Sous Windows, lancez `reconstruire-wrapper.bat` puis
`gradlew.bat` à la place.

Le keystore de signature des versions distribuées vit hors du dépôt ;
sans lui, le build utilise la signature debug, parfaite pour essayer
mais à ne pas distribuer. Package : `fr.phoenix.remote`.

## Licence

[MIT](LICENSE) — code réutilisable, en gardant la mention de
copyright. Copyright (c) 2026 Anthony.
