# Diseno: delegacion progresiva de responsabilidades de Home

## Objetivo

Reducir el acoplamiento y el tamano de `HomeActivity` sin modificar el aspecto,
el comportamiento, los tiempos de actualizacion ni las decisiones funcionales
del Home. La extraccion se hara por dominios pequenos y verificables, no mediante
un coordinador general que replique el objeto monolitico actual.

## Alcance

La primera fase delegara tres responsabilidades que actualmente permanecen en
`HomeActivity`:

- presentacion del estado de navegacion;
- presentacion del modo Performance Safety;
- decision y aplicacion del modo nocturno automatico.

La musica, el mapa, el arranque escalonado, los permisos, la telemetria de origen
y los collectors de `Flow` quedan fuera de esta fase. Tampoco se modificaran XML,
recursos visuales, preferencias persistidas ni valores temporales existentes.

Los cambios locales de densidad del Home Classic y el matcher debug de
`NotificationListenerService` son trabajo independiente y no formaran parte de
los commits de este refactor.

## Estrategia

La migracion sera progresiva y cada dominio se integrara en un commit separado.
Antes de mover implementacion se anadiran contratos que capturen la propiedad de
estado, la delegacion desde la Activity y la liberacion de referencias. Tras cada
extraccion, `HomeActivity` conservara unicamente la recepcion del evento y una
llamada estrecha al controlador correspondiente.

No se creara un `HomeCoordinator`. Los nuevos controladores no se conoceran entre
si y no recibiran `HomeActivity`, `LifecycleCoroutineScope`, servicios de hardware
ni gestores globales cuando una vista o un callback estrecho sea suficiente.

## HomeNavigationController

Este controlador sera propietario exclusivo del renderizado de la tarjeta de
navegacion existente:

- visibilidad de tarjeta y progreso;
- distancia, calle, ETA y maniobra;
- traduccion de `NavigationState.Maneuver` al recurso visual actual;
- limpieza de la presentacion cuando finaliza la navegacion.

Recibira las vistas necesarias durante `bind` y un estado de navegacion ya
normalizado. No iniciara aplicaciones, rutas o servicios y no observara
`NavigationState` directamente. `HomeActivity` mantendra el collector y delegara
cada emision mediante `render(state)`.

El controlador cancelara animaciones pendientes, retirara listeners si llegaran
a existir y soltara todas las vistas en `clear()`.

## HomePerformanceSafetyController

Este controlador sera propietario del estado de presentacion Safety compartido
por Card y Performance:

- activacion del widget Safety y visibilidad alternativa del tacometro;
- ultimo radar, autonomia y estados de grabacion CAN, Performance y FPS;
- actualizacion de las instancias existentes de `SafeRouteView`;
- entrega del mismo modo Safety al dashboard Card y al panel Cruise.

`HomeActivity` seguira recogiendo `MapSafetyState`, telemetria y estado de los
loggers. Solo enviara valores tipados al controlador. El controlador no arrancara
ni detendra grabaciones, no consultara el coche y no conservara la Activity.

Las consultas estaticas de diagnostico que ya forman parte del contenido visual
se convertiran en valores de entrada o proveedores estrechos para conservar el
instante actual de evaluacion sin introducir polling.

## HomeNightModeController

Este controlador concentrara la decision de modo nocturno manteniendo la misma
precedencia actual:

1. los modos forzados `on` y `off` prevalecen sobre cualquier automatismo;
2. en modo automatico, las luces del vehiculo se aplican cuando existe un dato
   conocido y cambia respecto al anterior;
3. el modo GPS reutiliza la ultima ubicacion valida y los mismos calculos solares;
4. el fallback horario conserva los umbrales existentes.

La aplicacion visual del tema seguira usando las rutas actuales de
`ThemeManager`. El controlador recibira callbacks estrechos para aplicar el tema
y sincronizar los LED fisicos, evitando conocer bindings, musica o dashboards.
La localizacion seguira siendo propiedad del controlador GPS existente;
`HomeActivity` solo entregara las actualizaciones relevantes.

## Ciclo de vida y datos

`HomeActivity` continuara siendo el unico propietario del ciclo de vida Android,
los collectors, permisos, `MapManager`, gestores de musica y telemetria. Los
controladores de esta fase:

- se construyen de forma perezosa o despues de disponer de sus vistas;
- no crean scopes, handlers, receivers ni tareas periodicas;
- exponen operaciones sincronas e idempotentes;
- implementan `clear()` cuando retienen vistas;
- toleran que Card o Performance no esten inflados.

El orden de entrega de eventos y el numero de escrituras visibles se mantendran.
No se combinaran collectors ni se introducira un nuevo estado global.

## Compatibilidad y rendimiento

La implementacion seguira siendo compatible con Android 9. El refactor no anade
reflexion, APIs modernas incompatibles, allocations en `onDraw`, animaciones,
capas, polling ni lecturas adicionales de preferencias. La extraccion puede
reducir trabajo duplicado mediante las mismas comprobaciones de cambio que ya
existen, pero no alterara cadencias ni umbrales.

Classic, Card y Performance conservaran sus bindings y resultados actuales. Los
perfiles PAPA y RUBEN seguiran leyendo las mismas preferencias y no se migraran
claves.

## Pruebas

Cada extraccion comenzara con pruebas en rojo y se verificara de forma aislada:

- tests puros para decisiones de navegacion, Safety y modo nocturno;
- contratos de propiedad para impedir que la logica vuelva a `HomeActivity`;
- contratos de ciclo de vida para comprobar `clear()` y ausencia de scopes;
- regresiones existentes de Home, mapas, telemetria y musica;
- suite JVM completa, compilacion Kotlin, guard de concurrencia y
  `git diff --check` al terminar.

No se generara APK. La validacion visual final en la radio quedara pendiente, ya
que este cambio no debe producir diferencias visuales observables.

## Secuencia de entrega

1. Extraer navegacion, por ser el dominio mas pequeno y aislado.
2. Extraer Performance Safety conservando las entradas actuales.
3. Extraer la decision de modo nocturno y sus efectos mediante callbacks.
4. Ejecutar la verificacion completa y revisar que los commits no incluyan
   cambios locales ajenos.

El exito no se medira solo por lineas eliminadas. La fase termina cuando cada
responsabilidad tenga un propietario unico, una interfaz pequena y pruebas que
demuestren que `HomeActivity` se limita a orquestarla.
