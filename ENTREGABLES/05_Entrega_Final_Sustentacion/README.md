# LNV TurnoDigital — IESTP «Luis Negreiros Vega»

Sistema integral de gestión de turnos de atención al estudiante con **backend concurrente en Java 21**, **persistencia transaccional en MySQL**, **código QR real con ZXing**, **analítica paralela Fork/Join** y **portales web reactivos** (`index.html`, `pantalla.html`, `intranet.html`).

> **Taller de Programación Concurrente 2026-II · Equipo 03 (Grupo 03 · Turno Digital N.° 9)**  
> Carrera de Computación e Informática · IV Ciclo Nocturno

---

## Portales del sistema

| Archivo | Módulo | Descripción |
| :--- | :--- | :--- |
| `index.html` | **Portal del Estudiante (Público)** | Dividido en 2 secciones (*Solicita tu turno* y *Mi Turno y Consulta*). Permite elegir oficina/trámite, validar DNI único por turno activo (`HTTP 409`), solicitar atención **Regular** o **Preferencial** (Ley N.° 27408), visualizar el **Comprobante QR (ZXing PNG)** y recibir alertas en el celular (sonido, vibración y aviso). |
| `pantalla.html` | **Pantalla Pública (TV del Hall)** | Tablero en tiempo real para televisor o proyector del hall principal con último llamado destacado, timbre institucional, estado de ventanillas, próximos turnos y modo pantalla completa. |
| `intranet.html` | **Consola Privada (Intranet)** | Protegida por inicio de sesión por rol. Incluye **Atención en Ventanilla** (llamar, validar acreditación preferencial o reclasificar a regular, **Validador QR (ZXing)**, iniciar, finalizar, derivar, cancelar y pausar) y **Panel de Supervisor** (KPIs, anti-inanición 3:1, invariante matemática, escenario Equipo 03 de 20 turnos, prueba de saturación de 100, carrera CAS y bitácora de auditoría). |

---

## Estructura del proyecto

```text
├── src/com/lnv/turnodigital/
│   ├── EstadoVentanilla.java          # DISPONIBLE, LLAMANDO, ATENDIENDO, PAUSA, DESHABILITADA
│   ├── EstadoTurno.java               # EN_COLA, LLAMANDO, ATENDIENDO, FINALIZADO, CANCELADO
│   ├── PrioridadTurno.java            # PREFERENCIAL (Ley 27408) y REGULAR
│   ├── NumeroDeTurno.java             # Entidad inmutable con comprobante y reclasificación
│   ├── GestorColas.java               # Monitor ReentrantLock(true) + Condition + anti-inanición 3:1 + CAS
│   ├── GeneradorNumerosDeTurno.java   # AtomicInteger + ReentrantLock (reinicio) + CompletableFuture
│   ├── ServicioNotificacion.java      # CopyOnWriteArrayList + ReentrantReadWriteLock(true)
│   ├── VentanillaWorker.java          # Consumidor Runnable sin espera activa
│   ├── EstadisticasForkJoin.java      # RecursiveTask (Entregable 3) con warmup JVM, nanoTime() y speedup
│   ├── ServicioQR.java                # Generación PNG y decodificación/validación ZXing + SHA-256
│   ├── MainSimulacion.java            # Suite completa: Grupo 03 (20 turnos), cota 100, CAS, Fork/Join y QR
│   ├── ConfiguracionBD.java           # Lector seguro de config.properties (crea plantilla si falta)
│   ├── RepositorioMySQL.java          # Transacciones JDBC (commit/rollback) y prueba de falla controlada
│   ├── PruebasEstresBD.java           # Pruebas de estrés MySQL (20, 35 y 50 hilos) + rollback
│   └── ServidorWebTurnoDigital.java   # HttpServer Java 21 (Virtual Threads) + API REST + archivos web
├── sql/
│   └── schema_lnv_turnodigital.sql    # Esquema MySQL/MariaDB + oficinas y ventanillas iniciales
├── lib/                               # zxing-core-3.5.3.jar, zxing-javase-3.5.3.jar, mysql-connector-j-8.4.0.jar
├── js/
│   ├── tailwind-config.js             # Paleta institucional LNV compartida
│   └── turno-core.js                  # Puente dual (API Java 21 + MySQL o localStorage/BroadcastChannel)
├── config.example.properties          # Plantilla de configuración (sin credenciales reales)
├── compilar.ps1                       # Compilación JDK 21 (UTF-8) hacia out/
├── ejecutar.ps1                       # Ejecución por modo: simulacion | forkjoin | bd | web
├── index.html
├── pantalla.html
└── intranet.html
```

---

## Arquitectura concurrente implementada

1. **Productor–Consumidor acotado con prevención de inanición (3:1)**: `GestorColas` protege la cola con `ReentrantLock(true)` y `Condition`, respetando prioridad `PREFERENCIAL > REGULAR` y adelantando automáticamente 1 turno `REGULAR` tras 3 `PREFERENCIAL` consecutivos si hay espera regular (evitando starvation).
2. **Reserva atómica de cupo + correlativo**: `encolarSiHayCupo` adquiere `lockCola` antes de incrementar `AtomicInteger`, garantizando `0` saltos al rechazar excedentes con `HTTP 503`.
3. **Unicidad por DNI (`HTTP 409`) y CAS (`ConcurrentHashMap.replace`)**: impide doble emisión por estudiante activo y resuelve carreras entre cancelar y llamar en una única transición ganadora.
4. **Entregable 3 — Paralelismo Fork/Join + QR real con ZXing**:
   - `EstadisticasForkJoin` extiende `RecursiveTask` con `new ForkJoinPool(nucleos)` (cerrado en `finally`), warmup de JIT, medición con `System.nanoTime()` y cálculo de *speedup* frente al algoritmo secuencial.
   - `ServicioQR` genera archivos `.png` reales en `qrs/` y valida integridad con firma SHA-256 (`VALIDO`, `DUPLICADO`, `CANCELADO_O_NO_AUTORIZADO`, `INVALIDO_O_ALTERADO`).
5. **Hito 5 — Persistencia transaccional en MySQL**: `RepositorioMySQL` gestiona transacciones explícitas (`setAutoCommit(false)` / `commit()` / `rollback()`), incluyendo prueba de falla controlada que revierte sin dejar turnos huérfanos.

---

## Requisitos e instalación desde copia limpia

- **JDK 21** (`javac` / `java` 21 en `PATH` o Microsoft JDK 21 instalado).
- **XAMPP / MySQL 8+ o MariaDB** (opcional para el modo persistente en BD; si no está encendido, el servidor web opera en memoria Java 21).
- Las dependencias JAR ya están incluidas en `lib/`:

| Dependencia / Herramienta | Versión | Archivo / Ubicación |
| :--- | :--- | :--- |
| Java (JDK) | 21 LTS (`21.0.12.1`) | `PATH` o `C:\Program Files\Microsoft\jdk-21.0.12.101-hotspot\bin` |
| ZXing Core | `3.5.3` | `lib/zxing-core-3.5.3.jar` |
| ZXing JavaSE | `3.5.3` | `lib/zxing-javase-3.5.3.jar` |
| MySQL Connector/J | `8.4.0` | `lib/mysql-connector-j-8.4.0.jar` |

### 1. Configurar credenciales locales (sin exponer secretos en Git)

```powershell
Copy-Item config.example.properties config.properties
```

Edita `config.properties` según tu entorno local (este archivo está listado en `.gitignore`).

### 2. Crear la base de datos en MySQL (XAMPP)

1. Inicia **MySQL** desde el Panel de Control de XAMPP (puerto `3306`).
2. Importa el esquema SQL:

```powershell
Get-Content -Raw sql\schema_lnv_turnodigital.sql | C:\xampp\mysql\bin\mysql.exe -u root
```

### 3. Compilar y ejecutar (Windows PowerShell)

```powershell
# Compilar todo el proyecto Java 21
powershell -ExecutionPolicy Bypass -File .\compilar.ps1

# 1) Suite concurrente completa (Equipo 03 · 20 turnos, saturación 100, CAS, Fork/Join y ZXing QR)
powershell -ExecutionPolicy Bypass -File .\ejecutar.ps1 -Modo simulacion

# 2) Benchmark Fork/Join con 1.5M de registros
powershell -ExecutionPolicy Bypass -File .\ejecutar.ps1 -Modo forkjoin

# 3) Pruebas de estrés MySQL (20, 35 y 50 hilos) + prueba de rollback transaccional
powershell -ExecutionPolicy Bypass -File .\ejecutar.ps1 -Modo bd

# 4) Levantar el servidor web integrado (http://localhost:8080)
powershell -ExecutionPolicy Bypass -File .\ejecutar.ps1 -Modo web
```

Al ejecutar `-Modo web`, abre en el navegador:
- `http://localhost:8080/index.html` (Portal del Estudiante + QR ZXing PNG)
- `http://localhost:8080/pantalla.html` (Pantalla TV en vivo)
- `http://localhost:8080/intranet.html` (Consola de Ventanilla, Validador QR y Supervisor)

> Si se abre directamente en **GitHub Pages** sin servidor Java activo, `js/turno-core.js` cambia automáticamente a modo local (`localStorage` + `BroadcastChannel`) manteniendo todas las pantallas funcionales.

### 4. Verificación esperada desde copia limpia

1. `-Modo forkjoin`: ejecuta 3 warmups JVM y 5 repeticiones alternadas (`50,000` y `1,500,000` registros) con igualdad `EXACTA` entre secuencial y paralelo.
2. `-Modo simulacion`: valida 20/20 tickets únicos en 3 ventanillas (`CP-01`), saturación 100/100 con `HTTP 503` y `HTTP 409` (`CP-02`), reinicio bajo `ReentrantLock` (`CP-03`), carrera atómica CAS (`CP-04`), Fork/Join (`1,500,000`) y 5 casos QR ZXing (`VALIDO`, `DUPLICADO`, `CANCELADO_O_NO_AUTORIZADO`, `INVALIDO_O_ALTERADO` adulterado e ilegible).
3. `-Modo bd`: ejecuta cargas concurrentes de `20`, `35` y `50` hilos contra MySQL con `0` errores técnicos, conciliación `enviadas = confirmadas + rechazadas`, rollback controlado sin residuos y verificación SQL de estado final.
4. `-Modo web`: levanta `HttpServer` (Virtual Threads) en `:8080`, sirve `/index.html`, `/pantalla.html` y `/intranet.html`, y expone `/api/estado`, `/api/turnos` y `/api/qr/validar`.

---

## Credenciales de demostración (`intranet.html`)

| Usuario | PIN | Rol |
| :--- | :--- | :--- |
| `ventanilla1` | `1001` | Personal · Ventanilla 01 |
| `ventanilla2` | `1002` | Personal · Ventanilla 02 |
| `ventanilla3` | `1003` | Personal · Ventanilla 03 |
| `supervisor` | `2026` | Supervisor · Acceso Total |
