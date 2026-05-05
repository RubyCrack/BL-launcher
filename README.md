<img width="1672" height="941" alt="BlackBird Design" src="https://github.com/user-attachments/assets/f3ac0e92-5acc-496c-b2c0-884274b19696" />



# 🦅 BlackBird Launcher (BL-launcher)

Un Launcher de Android personalizado y ultraligero diseñado específicamente para radios de coche (Head Units). 

Inspirado en las interfaces premium de Smart TV (estilo HBO/Netflix), este launcher soluciona el problema de compartir el coche permitiendo seleccionar rápidamente "Quién está conduciendo" para cargar las apps favoritas de cada conductor de forma automática.

<img width="1257" height="704" alt="{9E9D47D8-63BD-49F3-9469-52BA5581F0AE}" src="https://github.com/user-attachments/assets/9bceb91b-4540-4484-b225-a758e08d088f" />


---

## ✨ Características Principales (Features)
* **Gestión de Perfiles Dual:** Interfaz rápida para elegir entre dos conductores principales (ej. Perfil 1 y Rubén).
* **Auto-Lanzamiento Inteligente:** Recuerda la última sesión y lanza el launcher por defecto de ese usuario. Incluye un retardo de 2.5 segundos que permite cancelar la acción si se desea cambiar de perfil.
* **Imágenes Blindadas:** Las fotos de perfil seleccionadas se clonan y guardan de forma local y privada en la app. No se perderán aunque se borren de la galería del coche o se extraiga el USB.
* **Diseño Premium XL:** Círculos de gran tamaño (220dp), animaciones fluidas, centrado horizontal perfecto y visualización de fecha/hora.
* **Modo Administrador Seguro:** Menú de configuración para cambiar nombres y fotos con reseteo automático de sesión al guardar cambios.
* **NullSafety & Anti-Crashes:** Código Kotlin blindado contra errores de interfaz y bucles infinitos de reinicio.

---

## ⚙️ Hardware y Compatibilidad
Este proyecto está optimizado para funcionar en entornos de radio de coche con Android, (radio con el que se ha hecho las pruebas):

* **Sistema Operativo:** Android 9.0 (API Nivel 28)
* **Resolución Optimizada:** 1024 x 600 (Orientación Horizontal / Landscape)
* **Procesador (SoC):** Compatible con placas base **AutoChips AC8257**.
* **Vehículo de Pruebas:** Citroën C4

---

## 🛠️ Stack Tecnológico
* **Lenguaje:** Kotlin 100%
* **Entorno:** Android Studio
* **Diseño:** XML Clásico con ViewOutlineProvider para recortes circulares dinámicos.
* **Persistencia:** SharedPreferences y almacenamiento de archivos local (File I/O).

---

## 🚀 Instalación
1. Descarga el archivo `BlackBird_v1.1.apk` desde la sección de **Releases** (o compílalo tú mismo con Android Studio).
2. Al pulsar el botón "Home" del coche, selecciona **BlackBird Launcher** y dale a "Siempre".

---

*Desarrollado con pasión para mejorar la experiencia de conducción diaria.* 🚗💨
