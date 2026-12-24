# Phoenix Remote — Android

Phoenix Remote 0.1.3 (contrôle fiable validé en usage réel, lancement PhoenixFlix TV inclus). Application séparée,
package figé `fr.phoenix.remote`.

## Architecture

- `Proto.kt` — codec protobuf filaire minimal (varint + longueur),
  cadrage réseau. Aucune bibliothèque protobuf : la surface du
  protocole est minuscule.
- `PairingProtocol.kt` — appairage polo (port 6467), secret SHA-256
  lié aux deux clés RSA et au code affiché par la box.
- `RemoteProtocol.kt` — contrôle (port 6466) : configure, set_active,
  ping, touches.
- `Identity.kt` — identité TLS du profil : v1 AndroidKeyStore
  (0.1.0/0.1.1, conservée si déjà appairée) ou v2 logicielle RSA 2048
  chiffrée AES-256-GCM par une clé d'enveloppe AndroidKeyStore
  (0.1.2, migration seulement si profil non appairé) ;
  `IdentityEnvelope.kt` — enveloppe chiffrée et décision de migration.
- `ClientCertificate.kt` — construction X.509 v3 originale du
  certificat compatible (basicConstraints CA:TRUE, SAN).
- `TlsCompat.kt` — variantes TLS bornées et journalisées, résumé
  d'erreur exact expurgé.
- `ProfileStore.kt` — profil sans aucun secret (adresse, nom,
  empreinte publique du certificat de la box).
- `RemoteEngine.kt` — sessions TLS, épinglage du certificat de la box,
  reconnexion automatique sans code, écrivain de contrôle sérialisé
  hors thread d'interface, file de touches bornée, lancement
  PhoenixFlix TV par app link ; `ControlQueue.kt` — file testable.
- `Discovery.kt` — mDNS `_androidtvremote2._tcp` via NsdManager,
  sans permission de localisation, résolutions séquentielles
  anti-crash ; `DiscoveryLogic.kt` — déduplication testable.
- `DiagLog.kt` — journal de diagnostic expurgé par construction.
- `Ui.kt` / `MainActivity.kt` — interface Compose, charte Charbon feu,
  écran télécommande repris de la maquette 0.4 validée.

Références protocole (implémentation originale, aucun code copié) :
polo.proto du projet AOSP google-tv-pairing-protocol ; comportement
documenté par la bibliothèque androidtvremote2 (Apache-2.0).

## Signature

Le keystore de signature vit hors du dépôt, dans le dossier
personnel du mainteneur (`keystore.properties` non versionné,
permissions restreintes). Ne jamais le copier dans le dépôt ni le
livrer. Sans ce fichier, le build retombe sur la signature debug :
parfait pour essayer, à ne pas distribuer.

## Build

Prérequis : JDK 17 et Android SDK (compileSdk 35). Depuis ce
dossier `android/` :

Le dépôt ne contient aucun binaire : logo et icônes validés en
texte base64 (`app/src/main/logo-b64/`), reconstruits
automatiquement à la compilation ; wrapper Gradle à reconstruire
une fois après un clone frais.

```bash
./reconstruire-wrapper.sh   # une seule fois, clone frais
./gradlew :app:assembleRelease
./gradlew :app:testReleaseUnitTest
```

Sous Windows : `reconstruire-wrapper.bat` puis `gradlew.bat`.
