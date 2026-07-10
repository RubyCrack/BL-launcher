# Diseño: delegación del dashboard Home Card

## Objetivo

Reducir la responsabilidad de `HomeActivity` sin cambiar el comportamiento de Home ni
alterar el ciclo de vida de Android. La primera extracción se limita al dashboard
`card`, que concentra el mayor número de referencias de vista y wiring específico.

## Decisión

Se creará `HomeCardDashboardController` en `ui.home.dashboard` como dueño del binding
`ActivityHomeCardBinding` y de la configuración visual exclusiva de Card.

No se creará todavía una interfaz común para Classic, Card y Performance. El único
controlador comparable, `HomePerformanceDashboardController`, demuestra el patrón,
pero los tres modos todavía no comparten una superficie de responsabilidades estable.
La interfaz común se considerará solo después de validar Card.

## Responsabilidades

`HomeCardDashboardController` será responsable de:

- Publicar las referencias exclusivas de Card en `HomeViews`.
- Exponer una operación idempotente para inflar el contenido diferido del mapa y
  resolver las vistas que aparecen tras el `ViewStub`.
- Cablear interacciones visuales propias de Card mediante callbacks recibidos:
  refresco de tiempo, zoom del mapa, centrado, brújula y volumen.
- Conservar las referencias de Card necesarias para que Home configure controladores
  ya existentes de música, teléfono, navegación y seguridad.

`HomeActivity` continuará siendo responsable de:

- Crear el binding, decidir el dashboard activo y ejecutar el ciclo de vida Android.
- Mantener y liberar `MapManager`, GPS, permisos, navegación externa y servicios.
- Recoger los `Flow` de música, tiempo, telemetría, navegación y CAN.
- Entregar estados a los controladores y gestionar reglas que cruzan dashboards.

El controlador no recibirá `Activity`, `MapManager`, `LifecycleCoroutineScope` ni
clientes hardware. Las acciones que dependen de ellos se inyectarán como lambdas.

## Flujo

1. `HomeActivity` crea `ActivityHomeCardBinding` y construye
   `HomeCardDashboardController` con callbacks de interacción.
2. `bindShell()` publica las vistas disponibles en el primer frame en `HomeViews`.
3. Tras el primer frame, `inflateMapContent()` infla el `ViewStub`, resuelve las
   vistas diferidas y conecta los controles de mapa.
4. `HomeActivity` crea o reanuda `MapManager` usando las referencias ya resueltas.
5. Los controladores existentes continúan usando `HomeViews`; no se cambian sus APIs
   en esta fase.

## Compatibilidad y seguridad

- Los tres dashboards conservan el mismo XML, preferencias y comportamiento visible.
- El mapa Card mantiene su inicialización diferida tras el primer frame.
- La inflación del stub será idempotente para impedir errores al recrear la Activity.
- Las acciones de mapa serán no-op seguras si `MapManager` aún no está disponible.
- No se moverán collectors, listeners de ciclo de vida, ni acceso a servicios OEM.

## Verificación

- Pruebas unitarias para las decisiones puras que se extraigan durante la implementación.
- `:app:testDebugUnitTest`.
- `:app:assembleDebug`.
- `git diff --check`.
- Prueba manual de Card: inicio frío, recreación, zoom, brújula, volumen, refresco de
  tiempo, mapa tras el primer frame y cambio de dashboard.

## Trabajo posterior

Después de validar esta extracción, la siguiente fase será un
`HomeCardTelemetryRenderer` para mover el renderizado exclusivo de RPM, velocidad y
Safe Route. No forma parte de esta entrega.
