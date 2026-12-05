# LNV TurnoDigital — IESTP «Luis Negreiros Vega»

Sistema web de gestión de turnos de atención al estudiante con simulación del núcleo concurrente (**Java 21 Core**), separación de portales por rol, cola con prioridad preferencial y sincronización en vivo entre pantallas.

> **Proyecto Integrador 2026-II · Equipo 03**  
> Carrera de Computación e Informática · IV Ciclo Nocturno

---

## Portales del sistema

| Archivo | Módulo | Descripción |
| :--- | :--- | :--- |
| `index.html` | **Portal del Estudiante (Público)** | Dividido en 2 secciones (*Solicita tu turno* y *Mi Turno y Consulta*). Permite elegir oficina/trámite, validar DNI único por turno activo (`HTTP 409`), solicitar atención **Regular** o **Preferencial** (Ley N.° 27408), consultar por código o DNI y recibir alertas en el celular (sonido, vibración y aviso en pantalla). |
| `pantalla.html` | **Pantalla Pública (TV del Hall)** | Tablero en tiempo real para televisor o proyector del hall principal con último llamado destacado, timbre institucional, estado de ventanillas, próximos turnos y modo pantalla completa. |
| `intranet.html` | **Consola Privada (Intranet)** | Protegida por inicio de sesión por rol. Incluye el módulo de **Atención en Ventanilla** (llamar, validar atención preferencial o reclasificar a regular, iniciar, finalizar, derivar, cancelar y pausar) y el **Panel de Supervisor** (KPIs, invariante matemática, laboratorio de concurrencia y bitácora de auditoría). |

---

## Estructura de la carpeta

```text
├── index.html             # Portal público del estudiante
├── pantalla.html          # Pantalla pública (TV del hall principal)
├── intranet.html          # Consola privada (Ventanilla y Supervisor)
├── js/
│   ├── tailwind-config.js # Paleta institucional compartida (Tailwind CDN)
│   └── turno-core.js      # Núcleo lógico, cola de prioridad y sincronización multi-pestaña
├── .gitignore
├── .nojekyll              # Despliegue estático directo en GitHub Pages
└── README.md
```

---

## Arquitectura concurrente modelada

El núcleo en [`js/turno-core.js`](js/turno-core.js) refleja la lógica de concurrencia del proyecto:

- **`AtomicInteger` (`atomicCorrelativo`)**: emisión de códigos correlativos únicos sin saltos ni duplicados (`0` colisiones).
- **`PriorityBlockingQueue(100)`**: ordenamiento por prioridad (`PREFERENCIAL` sobre `REGULAR`) y orden FIFO interno (`queueSeq`), con control de saturación (`HTTP 503`).
- **`ConcurrentHashMap` + control por DNI (`HTTP 409 Conflict`)**: impide que un mismo DNI/código registre más de un turno activo (`EN_COLA`, `LLAMANDO`, `ATENDIENDO`) simultáneamente.
- **Validación y reclasificación preferencial**: el personal de ventanilla valida la acreditación preferencial al iniciar atención o reclasifica el turno a `REGULAR` devolviéndolo a la fila general.
- **`ReentrantLock` (Reinicio diario)**: bloquea el reinicio del correlativo si existen turnos en espera o en atención.
- **Invariante matemática verificada**:  
  `Emitidos = En Cola + En Atención + Atendidos + Cancelados`

---

## Credenciales de demostración (`intranet.html`)

| Usuario | PIN | Rol |
| :--- | :--- | :--- |
| `ventanilla1` | `1001` | Personal · Ventanilla 01 |
| `ventanilla2` | `1002` | Personal · Ventanilla 02 |
| `ventanilla3` | `1003` | Personal · Ventanilla 03 |
| `supervisor` | `2026` | Supervisor · Acceso Total |

---

## Cómo probar o publicar en GitHub Pages

1. **Prueba local**: abre `index.html`, `pantalla.html` e `intranet.html` en pestañas distintas del mismo navegador; los cambios se sincronizan en tiempo real mediante `localStorage` y `BroadcastChannel`.
2. **GitHub Pages**: al subir este repositorio a GitHub, activa **Settings → Pages → Deploy from a branch (`main` / `/ (root)`)** para tener el portal disponible en línea al instante.
