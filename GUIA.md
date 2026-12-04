# Despertador — guía para compilar, instalar y probar

App de alarma para personas de sueño pesado:

- **Etapa 1:** suena a la hora programada con un tono suave que sube poco a poco.
- **Etapa 2:** a los 10 minutos, si no la apagas, suena más fuerte.
- **Etapa 3:** a los 20 minutos suena al volumen máximo y vibra.
- **Silencio automático:** si nadie la apaga, se silencia sola 15 minutos después y deja un aviso.
- **Reto para apagarla:** resolver 2 operaciones de matemáticas (opcional por alarma).
- **Posponer:** 2 veces como máximo. Al volver, sigue en la misma etapa.
- **Apagado de emergencia:** mantener presionado 5 segundos y confirmar.
- **Sigue funcionando:** con el celular bloqueado, en silencio, con No molestar, con la app cerrada y después de reiniciar.

---

## 1. Abrir el proyecto en Android Studio

1. Instala **Android Studio** (la versión estable) desde developer.android.com/studio.
2. Descomprime `despertador-proyecto.zip`.
3. En Android Studio: **File > Open** y elige la carpeta `despertador`.
4. Espera a que termine la sincronización (barra de abajo). La primera vez descarga varias cosas y puede tardar 5–15 minutos.
5. Si Android Studio ofrece **actualizar el plugin de Android (AGP Upgrade Assistant)**, toca **"Don't ask again for this project"** o cierra el aviso. El proyecto ya trae versiones que funcionan juntas.

### Si la sincronización falla

- **Error que menciona la versión de Java** ("Unsupported class file major version" o similar): ve a **Settings > Build, Execution, Deployment > Build Tools > Gradle > Gradle JDK** y elige una versión **17** o **21**. Si no tienes ninguna, en ese mismo menú usa **Download JDK** y elige la 17.
- **Plan B (siempre funciona):**
  1. **File > New > New Project > No Activity**.
  2. Pon nombre `Despertador`, paquete `com.samuel.despertador`, lenguaje Kotlin y **Minimum SDK: API 26**.
  3. Cierra Android Studio. En la carpeta del proyecto nuevo, **reemplaza la carpeta `app/src/main`** por la de este proyecto.
  4. Vuelve a abrirlo. Si te deja elegir, revisa que en `app/build.gradle.kts` diga `minSdk = 26`.

## 2. Probarla en tu celular (versión de prueba)

1. En el celular, activa las **Opciones de desarrollador**: Ajustes > Acerca del teléfono > Información de software > toca 7 veces **Número de compilación**.
2. En Opciones de desarrollador activa **Depuración USB**.
3. Conecta el celular por cable USB y acepta el aviso que aparece en la pantalla.
4. En Android Studio elige tu celular arriba y toca el botón verde **▶ Run**.

Otra forma: **Build > Build App Bundle(s) / APK(s) > Build APK(s)**. El archivo queda en `app/build/outputs/apk/debug/app-debug.apk`. Pásalo al celular e instálalo.

## 3. Configurar la app (la primera vez)

Al abrir la app verás una lista de verificación. Toca **Permitir** o **Activar** en cada punto hasta que diga **"✅ Todo listo"**:

1. Notificaciones.
2. Pantalla completa (Android 14 o más nuevo).
3. Alarmas exactas.
4. Batería sin restricciones.
5. **Samsung: "Apps que nunca se suspenden".** Es el punto más importante en Samsung. Si la app no está ahí, Samsung puede dormirla después de unos días y la alarma no suena.

## 4. Pruebas antes de confiar en ella

Toca **"Probar (1 min)"**. Es una alarma de prueba con etapas cada 1 minuto:

| Prueba | Qué hacer | Qué debe pasar |
|---|---|---|
| A. Pantalla bloqueada | Toca "Probar", bloquea el celular y espera | Al minuto aparece la alarma encima del bloqueo |
| B. Las 3 etapas | No la apagues | Minuto 1 suave, minuto 2 más fuerte, minuto 3 máximo y vibración |
| C. Reto | Resuelve las 2 operaciones | Se apaga y el volumen vuelve a como estaba |
| D. Silencio automático | No la apagues nunca | A los 5 minutos de programarla se silencia sola y deja un aviso |
| E. Modo silencio y No molestar | Ponlos y repite A | Debe sonar igual |
| F. App cerrada | Repite A, pero antes cierra la app desde Recientes | Debe sonar igual |
| G. Reinicio | Programa una alarma normal para dentro de 5 min, reinicia y **no desbloquees** | Debe sonar con el celular aún bloqueado |
| H. Varios días | No abras la app en 4 o 5 días | La alarma debe seguir sonando |

Si alguna prueba falla, anota cuál y qué pasó (o toma captura) para revisarlo.

## 5. Generar el APK para compartir

1. **Build > Generate Signed App Bundle or APK > APK**.
2. **Create new…** para crear tu llave (keystore). Ponle contraseña y tus datos.
3. **Guarda el archivo `.jks` y sus contraseñas en dos lugares seguros.** Sin ese archivo no podrás sacar actualizaciones que se instalen encima de la versión anterior.
4. Elige **release** y termina. El APK queda en `app/release/app-release.apk`.
5. Compártelo por Google Drive o por WhatsApp **como documento**.

### Qué decirle a quien la instale

- Android pedirá permitir **"Instalar apps desconocidas"** para WhatsApp, Chrome o Archivos. Después de instalar se puede desactivar.
- Google Play Protect puede decir que la app no es conocida o pedir analizarla. Es normal en apps que no están en la Play Store. Instálala solo si se la mandaste tú directamente.
- Al abrirla, debe completar la lista de verificación del punto 3.

> Nota: Google está empezando a exigir que los desarrolladores se registren para que sus apps se puedan instalar fuera de la Play Store. En 2026 empezó en algunos países y se espera que llegue a todo el mundo en 2027. Hay una cuenta gratuita de "distribución limitada" para compartir con pocos dispositivos. Revisa esto antes de compartirla con mucha gente.

## 6. Cosas que puedes cambiar fácil

| Qué | Dónde |
|---|---|
| Nombre de la app | `app/src/main/res/values/strings.xml` |
| Minutos entre etapas (10) | `stepMinutes` en `Store.kt` |
| Minutos antes de silenciarse sola (15) | `capMinutes` en `Store.kt` |
| Volumen de cada etapa | `stageSound` en `AlarmService.kt` |
| Operaciones a resolver (2) | `PROBLEMS_TO_SOLVE` en `AlarmActivity.kt` |
| Veces que se puede posponer (2) | `MAX_SNOOZE` en `AlarmService.kt` |
| Tonos | `app/src/main/res/raw` (mismos nombres, formato .ogg) |

## Seguridad

- La app nunca bloquea el botón de encendido ni las llamadas de emergencia.
- El apagado de emergencia existe por si alguien lo necesita.
- Al terminar, el volumen de alarma vuelve a como lo tenías.
- La app ayuda a despertar, pero no reemplaza a un médico si alguien tiene un problema de sueño.
