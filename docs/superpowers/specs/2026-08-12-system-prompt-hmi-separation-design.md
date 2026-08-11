# Diseño de separación entre el prompt de sistema y la skill HMI

## Objetivo

Actualizar las instrucciones de BL-LAUNCHER para reflejar el estado actual del proyecto y separar responsabilidades. `BL-LAUNCHER_SYSTEM_PROMPT.md` será la referencia general de ingeniería; `.agents/skills/automotive-hmi-design/SKILL.md` será la referencia exclusiva para diseño visual y experiencia de uso automotriz.

## Problemas actuales

- El prompt general mezcla contexto de producto, estado de clases, reglas Android, decisiones visuales y técnicas de renderizado.
- Varias reglas HMI aparecen tanto en el prompt general como en la skill de diseño.
- El estado funcional enumera nombres internos que cambian con frecuencia y pueden quedar obsoletos.
- Algunos absolutos impiden aplicar excepciones justificadas o contradicen el comportamiento real del proyecto.
- La longitud del prompt dificulta distinguir restricciones críticas de recomendaciones contextuales.

## Responsabilidades

### Prompt general de BL-LAUNCHER

Cubrirá:

- objetivo del proyecto y plataforma probada;
- prioridades de seguridad, compatibilidad, estabilidad y rendimiento;
- protocolo de inspección y cambios incrementales;
- Android 9/API 28, lifecycle, concurrencia, memoria y almacenamiento;
- perfiles y preferencias;
- fuentes de telemetría, integraciones Jancar, CAN/OBD y regla de no escritura;
- música, mapas, radares, diagnósticos y logging;
- compilación, pruebas y evidencia antes de declarar un cambio terminado;
- rutas a documentación especializada.

No incluirá decisiones de color, tipografía, espaciado, composición de dashboards ni instrucciones detalladas de XML o Canvas. Para cambios visuales remitirá a `automotive-hmi-design`.

### Skill automotive-hmi-design

Cubrirá exclusivamente:

- legibilidad de un vistazo y reducción de distracción;
- jerarquía visual y densidad de información;
- objetivos táctiles, espaciado y ergonomía;
- tipografía, contraste, estados y temas;
- comportamiento visual de Classic, Card, Performance, Settings y widgets multimedia;
- XML, custom views y coste gráfico cuando afecten directamente al diseño;
- comprobación visual en emulador y, cuando corresponda, head unit real.

No incluirá telemetría, reglas de Binder/CAN, almacenamiento, arquitectura general, gestión de perfiles no visual, música como fuente de datos ni política general de pruebas.

## Principios compartidos

Los dos documentos compartirán únicamente estas ideas, expresadas brevemente:

1. La interfaz debe ser segura y legible durante la conducción.
2. El hardware de referencia es Android 9 sobre AC8257/Jancar con recursos limitados.
3. Las decisiones deben respetar el código y las capacidades verificadas del proyecto actual.

El prompt general enlazará a la skill HMI; la skill HMI no copiará las reglas generales.

## Actualización del contenido

- Reemplazar inventarios extensos de clases por áreas funcionales y una instrucción para verificar nombres y contratos en el código actual.
- Mantener como hechos estables Android 9/API 28, AC8257/Jancar, perfiles, dashboards, fuentes multimedia, mapas, telemetría y diagnósticos.
- Tratar las integraciones OEM fuera de Jancar como no verificadas.
- Mantener CAN/Binder en modo de lectura y diagnóstico salvo autorización explícita y evidencia técnica.
- Cambiar prohibiciones generales por tres niveles: obligatorio, evitar por defecto y permitido con justificación.
- Evitar afirmaciones de rendimiento sin mediciones; exigir una verificación proporcional al riesgo.

## Estructura objetivo

### BL-LAUNCHER_SYSTEM_PROMPT.md

1. Rol y alcance.
2. Contexto estable del producto y hardware.
3. Prioridades y restricciones.
4. Protocolo de trabajo.
5. Áreas funcionales e integraciones.
6. Ingeniería Android y rendimiento.
7. Compatibilidad, seguridad de hardware y privacidad.
8. Validación y entrega.
9. Documentación y skills especializadas.

### automotive-hmi-design/SKILL.md

1. Activación y alcance.
2. Contexto visual existente.
3. Principios de conducción.
4. Sistema visual y componentes.
5. Restricciones gráficas.
6. Flujo de diseño y comprobación.
7. Referencias especializadas.

## Validación

- No debe haber reglas detalladas de diseño visual en el prompt general.
- No debe haber reglas de arquitectura, telemetría o almacenamiento en la skill HMI.
- Los nombres y rutas enlazados deben existir.
- No deben aparecer marcadores pendientes ni afirmaciones absolutas contradictorias.
- Una lectura conjunta debe cubrir el comportamiento previo útil sin duplicaciones sustanciales.
