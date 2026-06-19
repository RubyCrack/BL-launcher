# Diseño: clima de Home Card y System Health

## Objetivo

Mejorar dos zonas concretas sin rediseñar la aplicación ni alterar su lógica:

- El widget de hora, temperatura y conectividad de `activity_home_card.xml`.
- La presentación de `tab_general_health.xml` y sus cabeceras desplegables.

La prioridad es la lectura rápida en una radio Android 9, seguida de objetivos táctiles seguros, compatibilidad con temas y coste gráfico bajo.

## Home Card: clima

Se conserva el tamaño exterior actual del widget y su posición entre las guías del 18% y 32%. No se modifica el reparto mapa/columna derecha ni el widget musical.

Cambios:

- Mantener hora y temperatura como datos principales, con números condensados y sin `letterSpacing` negativo.
- Dar al bloque horario un ancho estable de 92dp y centrar hora y fecha para que el divisor no se desplace según el día mostrado.
- Mostrar la hora a 27sp y la fecha a 13sp, limitada a una línea con elipsis.
- Aumentar la descripción meteorológica de 12sp a 14sp.
- Aumentar ciudad de 11sp a 12sp y conservar elipsis a una línea.
- Agrupar ciudad y `API/CAN/CACHE` sin separador expansible; mostrar la fuente a 13sp con ancho mínimo estable y sin animación.
- Reducir márgenes internos que no aportan separación útil para recuperar ancho para ciudad y descripción.
- Mantener los tres iconos de conectividad como indicadores no interactivos; tamaño visual entre 22dp y 24dp.
- Mantener los IDs y el flujo de actualización actuales.
- Subir únicamente la barra de progreso musical `block` 2dp, sin modificar los estilos `line` y `ring`.
- Evitar blur, sombras nuevas, gradientes animados y capas adicionales.

## Settings: System Health

Se conserva la raíz plana y el orden de hijos de `tab_general_health.xml`. Esto es obligatorio porque `SettingsHealthStatusController.setupCollapsibleSections()` localiza anclas y agrupa hijos directos por posición.

Cambios:

- Conservar todos los IDs existentes y las cuatro secciones desplegables actuales.
- Normalizar filas de estado a un mínimo de 64dp con padding horizontal de 16dp.
- Normalizar botones secundarios a un mínimo de 48dp y acciones principales a 56dp.
- Elevar textos de botones de 12-13sp a 14sp cuando el ancho lo permita.
- Mantener estados alineados a la derecha y permitir elipsis para valores largos.
- Sustituir el título inglés `System Health` por `Estado del sistema`.
- Ajustar las cabeceras desplegables creadas en Kotlin a 56dp mínimos y 16sp.
- Hacer las cabeceras compatibles con tema claro y oscuro mediante colores del tema, sin blanco fijo.
- Mantener el comportamiento colapsado, los listeners y la lógica CAN/OBD/mapa intactos.

No se dividirá todavía el XML en archivos `include`: hacerlo exige cambiar conjuntamente la estrategia de agrupación del controlador y no aporta una mejora visual necesaria en esta tanda.

## Estados y compatibilidad

- `API`, `CAN` y `CACHE` continúan usando el color calculado por `HomeWeatherUiState`.
- Los textos deben seguir siendo legibles con nombres de ciudad largos.
- Light y un tema oscuro deben conservar contraste suficiente.
- PAPA y RUBEN mantienen sus preferencias sin cambios.
- Classic y Performance no se modifican.

## Verificación

- Compilar `:app:assembleDebug`.
- Ejecutar tests unitarios.
- Comprobar Home Card con `API`, `CAN` y `CACHE`, además de ciudad larga.
- Comprobar System Health con las cuatro secciones abiertas y cerradas.
- Revisar Light y un tema oscuro a 1024x600.
- Confirmar que los botones tienen al menos 48dp y que no se corta ningún texto.
