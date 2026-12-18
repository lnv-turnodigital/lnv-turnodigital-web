# Guion de Sustentación (20 min) — LNV TurnoDigital · Equipo 03

**Proyecto:** LNV TurnoDigital (Grupo 03 · Turno Digital N.° 9)  
**Integrantes:** Jhennry Jordan Valladares Pardo · Camila Salome Berna Buleje · Moisés Martín Sandonas Morales  
**Protocolo oficial:** Semana 17 (`03_Protocolo_sustentacion.docx`) — Máximo **20 minutos** totales.

---

## 1. Preparación previa (antes del turno)

1. Abrir XAMPP Control Panel e iniciar **MySQL** (puerto `3306`).
2. Abrir una terminal PowerShell en la raíz del proyecto y verificar:
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\compilar.ps1
   powershell -ExecutionPolicy Bypass -File .\ejecutar.ps1 -Modo web
   ```
3. Tener abiertas 3 pestañas del navegador:
   - `http://localhost:8080/index.html` (Portal del Estudiante)
   - `http://localhost:8080/pantalla.html` (Pantalla Pública TV)
   - `http://localhost:8080/intranet.html` (Intranet: Ventanilla 01 / Supervisor)
4. Tener abierto en VS Code `GestorColas.java`, `EstadisticasForkJoin.java`, `ServicioQR.java` y `RepositorioMySQL.java`, además de `INFORME_TECNICO_FINAL_LNV_TURNODIGITAL.pdf` y `PRESENTACION_SUSTENTACION_EQUIPO_03.pptx`.

---

## 2. Distribución exacta de los 20 minutos

| Etapa (Protocolo S17) | Tiempo | Diapositivas | Responsable | Puntos clave a exponer |
| :--- | :--- | :--- | :--- | :--- |
| **1. Problema y objetivos** | **2 min** | `01`, `02`, `03` | **Camila Berna** | Saturación turno nocturno (SEC, TES, REG, BIE); invariante Grupo 03 (1 ticket = 1 ventanilla); RF/RNF y exclusiones. |
| **2. Arquitectura y tecnologías** | **3 min** | `04`, `05` | **Jhennry Valladares** | 3 capas: Portales HTML → Java 21 (`Virtual Threads` + `ZXing 3.5.3`) → JDBC MySQL 8/InnoDB (`config.example.properties` sin claves). |
| **3. Implementación concurrente** | **4 min** | `06`, `07` | **Jhennry + Moisés** | `GestorColas` (`ReentrantLock(true)` + `Condition` + anti-inanición 3:1 + afinidad híbrida + CAS `replace`), `ServicioNotificacion` (`ReadWriteLock`), `CompletableFuture`, `Fork/Join` (`RecursiveTask`), `READ_COMMITTED` + `rollback`. |
| **4. Demostración funcional en vivo** | **5 min** | `09` (+ navegador/terminal) | **Los 3 integrantes** | **Camila:** emite turno y muestra QR PNG; prueba DNI duplicado (`HTTP 409`). **Jhennry:** llama en Intranet, suena TV y valida QR (`VALIDO` → `DUPLICADO`). **Moisés:** ejecuta ráfaga y carrera CAS en Supervisor y muestra SQL/consola. |
| **5. Pruebas y rendimiento** | **2 min** | `08` | **Moisés Sandonas** | `CP-01` (20/20), `BD-20/35/50` (`0` errores + rollback FK `'XXX'`), `Fork/Join` `50k` (`0.58x–0.93x` overhead) vs `1.5M` (`4.53x` óptimo en `U=50,000`). |
| **6. Preguntas y defensa individual** | **4 min** | `10` | **Individual** | Cada integrante responde sobre su decisión técnica con ruta exacta de código/evidencia. |

---

## 3. Banco rápido de preguntas probables del docente

1. **¿Cómo garantizan la invariante del Grupo 03 (que un ticket no sea atendido por dos ventanillas)?**  
   En `GestorColas.obtenerSiguienteTurno()`, la extracción ocurre bajo `lockCola` (`ReentrantLock(true)`) y realiza una transición CAS atómica `estadosTurnos.replace(codigo, EN_COLA, LLAMANDO)`. Si otro hilo o una cancelación cambió el estado antes, `replace` devuelve `false` y nunca se asigna dos veces.
2. **¿Cómo evitan inanición si llegan muchos turnos preferenciales?**  
   `GestorColas.extraerCandidatoConPolitica()` cuenta `preferencialesSeguidos`. Al llegar a `3` consecutivos y existir espera en `colaRegular`, fuerza el adelantamiento de 1 turno `REGULAR` (`adelantosAntiInanicion`), además de usar `ReentrantLock(true)` con equidad FIFO.
3. **¿Por qué Fork/Join fue más lento con 50,000 registros y más rápido con 1,500,000?**  
   En `EstadisticasForkJoin`, 50,000 enteros/bytes caben en caché L1/L2 (~0.20 ms secuencial), por lo que crear tareas y coordinar `ForkJoinPool(12)` supera al cómputo (`0.58x–0.93x`). Con 1,500,000 registros, el cómputo amortiza la división y logra `4.53x` en `U=50,000` (32 hojas) con igualdad `equals()` exacta.
4. **¿Cómo demuestran que el QR es real y seguro?**  
   `ServicioQR` usa ZXing 3.5.3 (`MultiFormatWriter` + `MultiFormatReader`) para escribir/leer PNG reales (`qrs/SEC-001.png`), verifica una firma `SHA-256` truncada y controla relecturas en `lecturasPorCodigo` bajo `lockValidacion` (`VALIDO`, `DUPLICADO`, `CANCELADO_O_NO_AUTORIZADO`, `INVALIDO_O_ALTERADO`).
5. **¿Cómo protegen la integridad en MySQL bajo 50 hilos y cómo prueban el rollback?**  
   `RepositorioMySQL` usa `setAutoCommit(false)`, `TRANSACTION_READ_COMMITTED` + `SELECT ... FOR UPDATE` (evita gap-locks en InnoDB) y reintento ante `SQLState 40001`. En `probarFallaControladaConRollback()`, inserta una fila válida en `bitacora_eventos` y luego fuerza una violación FK (`oficina_id='XXX'`), verificando que `rollback()` deja `antes == despues` (`0` residuos).
