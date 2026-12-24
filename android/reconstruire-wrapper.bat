@echo off
rem Reconstruit gradle\wrapper\gradle-wrapper.jar depuis sa copie texte
rem base64 versionnee (le depot public ne contient aucun binaire).
rem A lancer une seule fois apres un clone frais, avant gradlew.bat.
cd /d "%~dp0"
if exist gradle\wrapper\gradle-wrapper.jar (
    echo gradle-wrapper.jar deja present, rien a faire.
    exit /b 0
)
certutil -decode gradle\wrapper\gradle-wrapper.jar.b64 gradle\wrapper\gradle-wrapper.jar >nul
echo gradle-wrapper.jar reconstruit.
