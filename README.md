# Biblioteca Gnosis Pro

Aplicación Android en Kotlin y Jetpack Compose para consultar tres guías originales de estudio sin conexión, importar libros PDF/TXT, guardar texto y enlaces, leer con voz española y buscar pasajes localmente.

## Requisitos

- JDK 17
- Android SDK Platform 34 y Build Tools 34.0.0
- Gradle 8.7 (se usa el wrapper incluido)

## Compilar

```bash
./gradlew assembleDebug
```

El APK se genera en `app/build/outputs/apk/debug/app-debug.apk`. GitHub Actions ejecuta la misma compilación en cada push a `main` y publica el APK como artefacto del workflow.

Los documentos y enlaces agregados se guardan en preferencias privadas de la aplicación. La extracción de texto de PDF se realiza localmente en el dispositivo.
