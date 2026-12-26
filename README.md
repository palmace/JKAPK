<table>
  <tr>
    <td valign="middle" align="center" width="148" bgcolor="#0B1613">
      <img src="app/src/main/res/drawable/logo.png" alt="JKAPK Logo" width="150" />
    </td>
    <td valign="middle">
      <h1 style="margin: 0; border: none;">JKAPK</h1>
      <p style="margin: 4px 0 0;">IDE Android/Kotlin ligero, inspector visual de flujos (<strong>FLAI</strong>) y editor aislado (<strong>HiaiCode</strong>) para dispositivos móviles.</p>
    </td>
  </tr>
</table>


<div align="center">

[![Platform](https://img.shields.io/badge/Platform-Android-3DDC84?logo=android&logoColor=white)](https://developer.android.com/)
[![Language](https://img.shields.io/badge/Language-Kotlin-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Build](https://img.shields.io/badge/Build-No--AGP%20%7C%20Termux-000000?logo=gnu-bash&logoColor=white)](#compilación-en-termux)
[![License](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](LICENSE-HIAI-GPL-3.0.txt)

*Desarrolla, inspecciona y comprende proyectos Kotlin/Android directamente desde tu teléfono.*

</div>

---

## ¿Por qué existe JKAPK?

Programar en dispositivos móviles suele estar limitado a editores de texto planos sin contexto o a configuraciones pesadas que requieren computadoras de escritorio. **JKAPK** nace para cerrar esa brecha con un doble propósito:

1. **Orientación educativa real:** No solo muestra código; permite **visualizar su estructura** en tiempo real mediante **FLAI**, transformando funciones, bucles y condicionales en diagramas de flujo y árboles interactivos. Ideal para estudiantes, autodidactas y cualquiera que quiera entender *cómo* funciona un algoritmo línea por línea.
2. **Capacidad para proyectos profesionales:** Ofrece un flujo de trabajo completo en **Termux** con compilación real de APKs sin depender del Android Gradle Plugin (AGP), diagnósticos de compilación, navegación directa a líneas y un editor independiente (**HiaiCode**) preparado para archivos grandes y edición intensiva.

---

## Características Principales

### HiaiCode — Editor Independiente (`HiaiEditorActivity`)
Diseñado en una *Activity* aislada del contenedor principal para eliminar desfases de scroll y lag en archivos extensos:
- **Resaltado de sintaxis (`HiaiSyntaxHighlighter`)**: Palabras clave, tipos, anotaciones (`@`), números, cadenas y comentarios (`//` y `/* */`) con *debounce* para mantener fluidez.
- **Highlighting contextual**: Línea activa resaltada, emparejamiento visual de llaves/paréntesis/corchetes (`{}`, `()`, `[]`) y coincidencia de búsqueda activa.
- **Autocompletado y Snippets (`HiaiMemberCatalog`)**: Sugerencias de palabras clave, identificadores del archivo y desplegable de miembros al escribir `.` (clases de Kotlin/Java y símbolos propios).
- **Herramientas de edición rápida**: Deshacer/Rehacer (`Undo`/`Redo`), **Ir a línea**, barra de **Buscar** (con *Siguiente*, *Aa* y *Palabra entera*), **Verificador de llaves**, duplicar línea, comentar (`//`), sangría (`+Tab`/`-Tab`), `Snip` y auto-cierre de pares (`Auto()`).
- **Gutter reactivo y navegación precisa**: Numeración de líneas alineada y sincronización exacta de retorno hacia `MainActivity` y `FLAI`.

### FLAI — Inspector Visual de Flujo (`com.palmace.flai`)
Convierte el código fuente en una representación gráfica clara e interactiva:
- Vista en modo **Flujo** y **Árbol** dentro de un panel deslizable (`FlaiHostPanel`).
- Salto bidireccional: toca cualquier nodo del diagrama para abrir **HiaiCode** exactamente en esa línea, y regresa resaltando el bloque modificado.
- Exportación visual de diagramas a PNG (`FlaiFlowchartPngExporter`).

### Compilación sin AGP en Termux
- Pipeline reproducible mediante `scripts/build-app-no-agp.sh` que compila el módulo `:engine`, procesa recursos con `aapt2`, compila Kotlin de `:app` y empaqueta el APK debug directamente en el dispositivo.

---

## Arquitectura del Proyecto

```text
JKAPK/
├── app/src/main/kotlin/com/palmace/
│   ├── jkapk/app/          # MainActivity, ciclo de vida, integración de workspaces y build
│   ├── hiai/               # HiaiCode: Editor independiente, sintaxis, catálogo y parser
│   └── flai/               # Motor de análisis e inspector visual de flujos/árboles
├── app/src/main/res/       # Layouts, temas e iconos (ic_launcher en mipmap-*, logo.png)
├── engine/                 # Motor de compilación Kotlin interno
└── scripts/
    └── build-app-no-agp.sh # Script de compilación manual en Termux
