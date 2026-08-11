# Diseño del README de producto y documentación

## Objetivo

Convertir el README de BlackBird Launcher en la puerta de entrada del proyecto: debe permitir que un propietario de una head unit entienda qué ofrece, compruebe la compatibilidad, vea la interfaz y pueda instalarlo. También debe orientar a colaboradores sin convertir la página principal en documentación interna.

## Audiencias

- **Usuarios de head units:** valor del launcher, compatibilidad, requisitos, instalación y limitaciones.
- **Evaluadores del proyecto:** capturas de alta calidad y lista concreta de funciones.
- **Colaboradores:** puntos de entrada para compilar, probar, entender la arquitectura y diagnosticar hardware.

## Estructura del README

1. Hero, nombre, propuesta de valor y badges factuales.
2. Galería de interfaz con capturas de emulador o render a alta resolución. Cada imagen usa datos ficticios y se presenta como interfaz representativa.
3. Funciones principales agrupadas por experiencia: paneles, navegación, música, personalización, automatización y diagnósticos.
4. Matriz de compatibilidad que separa Android genérico, AC8257/Jancar y dependencias opcionales (Google Maps, Torque/OBD-II).
5. Límites conocidos: radio, Bluetooth y CAN OEM dependen del firmware y no se garantizan fuera de Jancar/AC8257.
6. Instalación y actualización desde GitHub Releases.
7. Documentación para desarrollo: enlaces breves a arquitectura, compilación/pruebas, diagnóstico y guía de contribución.
8. Licencia, soporte y reporte de incidencias.

## Criterios de redacción

- No se expondrán nombres de clases, patrones internos ni explicaciones de implementación en las secciones de producto.
- Las promesas deben ser comprobables: se describirá la acción del usuario y el requisito, no superlativos absolutos.
- La compatibilidad se expresará con estados claros: compatible, disponible con requisito y no garantizado.
- La galería usará rutas locales versionadas en `docs/images/`; no habrá comentarios de marcador visibles en Markdown.

## Documentación complementaria

El README enlazará a documentación existente o a documentos que se incorporen con este trabajo. La documentación técnica incluirá estructura de paquetes, preparación del entorno, compilación, pruebas, diagnóstico y hallazgos de ingeniería inversa. La información sensible de dispositivos o registros personales no se publicará.

## Validación

- Verificar que los enlaces Markdown y las rutas de imágenes existen.
- Verificar que la compatibilidad descrita coincide con el manifiesto y los clientes de hardware presentes.
- Verificar el render de Markdown en GitHub: galería visible, tablas legibles y sin marcadores pendientes.
