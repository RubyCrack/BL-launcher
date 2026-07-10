# Diseño: delegación de telemetría del dashboard Home Card

## Objetivo

Reducir el renderizado específico de Card dentro de `HomeActivity` sin cambiar los
flujos de telemetría, el ciclo de vida del mapa ni el renderizado de Classic y
Performance.

## Decisión

Se ampliará `HomeCardDashboardController`; no se creará un renderer genérico ni una
clase adicional. El controlador ya es dueño del binding y de las vistas exclusivas de
Card, por lo que también será dueño de pintar su RPM, borde, tacómetro y modo Safety.

`HomePerformanceDashboardController` continuará renderizando Performance. Classic
permanecerá en `HomeActivity` porque no tiene todavía un controlador de dashboard
propio y extraerlo en esta entrega introduciría una frontera asimétrica mayor.

## Responsabilidades

`HomeCardDashboardController` añadirá:

- `renderTelemetry(state, nowMs)` para actualizar RPM, borde y tacómetro Card.
- `renderSweep(rpm, speed)` para el barrido de agujas inicial.
- `setSafetyMode(active)` para alternar tacómetro, Safe Route y texto RPM Card.
- `invalidateTelemetryCache()` para forzar el siguiente valor real tras el barrido.

El controlador mantendrá sus propios caches de texto, color y timestamp del tacómetro.
Solo escribirá en vistas Card o en la velocidad Card ya resuelta después del `ViewStub`.

`HomeActivity` conservará:

- La recepción y el almacenamiento de `TelemetryUiState`.
- El barrido de agujas, incluida la actualización de Classic y Performance.
- El renderizado Classic y las llamadas a `HomePerformanceDashboardController`.
- Las decisiones de Safety, estado CAN, radar, térmico, luces y modo noche.

## Flujo

1. `HomeActivity` recibe `TelemetryUiState`.
2. Si el barrido no está activo, Home pinta Classic y delega Card a
   `cardDashboard.renderTelemetry(state, nowMs)`.
3. Performance sigue recibiendo el mismo estado mediante `perfDashboard.onTelemetry`.
4. Durante el barrido, Home delega Card a `renderSweep`; Classic y Performance se
   mantienen con las rutas existentes.
5. Al terminar el barrido, Home invalida tanto su cache Classic como la cache Card
   antes de pintar el estado real retenido.

## Seguridad y rendimiento

- El límite actual de actualización del tacómetro se mantiene sin cambio funcional.
- El controlador acepta que las vistas de mapa/velocidad Card sean nulas antes del
  `ViewStub`; cada escritura es segura ante null.
- El modo Safety no modifica el estado de telemetría, solo las visibilidades Card.
- No se añaden listeners, coroutines, servicios ni referencias de Activity.

## Verificación

- Añadir una política pura probada para el límite temporal del tacómetro si se extrae.
- Ejecutar `:app:testDebugUnitTest`, `:app:assembleDebug` y `git diff --check`.
- Verificar manualmente Card normal y Safety, con telemetría real y durante el barrido
  inicial de agujas.
