# Bitácora de Pruebas Concurrentes — LNV TurnoDigital (Equipo 03)

**Proyecto:** LNV TurnoDigital (IESTP «Luis Negreiros Vega»)  
**Equipo 03:** Jhennry Jordan Valladares Pardo · Camila Salome Berna Buleje · Moises Martin Sandonas Morales  
**Fecha de verificación:** 11 de diciembre de 2026  

---

## 1. Suite de Simulación y Concurrencia (`.\ejecutar.ps1 -Modo simulacion`)

### CP-01 · Escenario Equipo 03 (20 tickets mixtos sobre 3 ventanillas + afinidad por área + anti-inanición 3:1)
- **Entrada:** 20 solicitudes concurrentes con mezcla `PREFERENCIAL` y `REGULAR` en las 4 áreas (`SEC`, `TES`, `REG`, `BIE`) consumidas por 3 `VentanillaWorker` (`V01: SEC+BIE`, `V02: TES`, `V03: REG`, con apoyo polivalente).
- **Resultado observado:**
  - `Emitidos: 20 | Atendidos únicos: 20 | Adelantos anti-inanición (3:1): 3 | Cola final: 0`
  - `Ventanilla 01 asignó (6): [V01 <- BIE-003 [PREFERENCIAL], V01 <- SEC-004 [PREFERENCIAL], V01 <- BIE-011 [REGULAR], V01 <- BIE-007 [PREFERENCIAL], V01 <- SEC-012 [REGULAR], V01 <- BIE-015 [REGULAR]]`
  - `Ventanilla 02 asignó (6): [V02 <- TES-001 [PREFERENCIAL], V02 <- TES-005 [PREFERENCIAL], V02 <- TES-009 [PREFERENCIAL], V02 <- SEC-008 [PREFERENCIAL], V02 <- TES-017 [REGULAR], V02 <- SEC-020 [REGULAR]]`
  - `Ventanilla 03 asignó (8): [V03 <- REG-002 [PREFERENCIAL], V03 <- REG-014 [REGULAR], V03 <- REG-006 [PREFERENCIAL], V03 <- REG-010 [PREFERENCIAL], V03 <- REG-018 [REGULAR], V03 <- TES-013 [REGULAR], V03 <- SEC-016 [REGULAR], V03 <- BIE-019 [REGULAR]]`
  - `Validación Equipo 03: INVARIANTE VERIFICADA (20/20 únicos, afinidad por área + apoyo polivalente sin inanición).`
  - `Orden verificado en V02 (TES): 1° REG-003 [PREF] -> 2° TES-002 [Afinidad TES] -> 3° SEC-001 [Apoyo SEC].`

### CP-02 / CP-03 · Estrés 16 productores (110 solicitudes → tope 100) + DNI duplicado (HTTP 409) + Reinicio diario (`ReentrantLock`)
- **Entrada:** 1 prueba previa con `CompletableFuture.validarSolicitudAsync()`, 1 DNI duplicado explícito (`74819203`), y ráfaga simultánea de 16 hilos productores (`CountDownLatch`).
- **Resultado observado:**
  - `Admitidos (201): 100 | Rechazados cota 100 (503): 10 | Bloqueados DNI (409): 1 | Correlativo: 100 | Tiempo: 873.2 ms`
  - `Reinicio diario (ReentrantLock): EXITOSO (correlativo restablecido a 000)` tras detener emisión (`emisionPausada = true`) y verificar `en_cola == 0` y `en_atencion == 0`.

### CP-04 · Carrera atómica CAS (`Cancelar` vs. `Ventanilla 01` vs. `Ventanilla 02`)
- **Resultado observado:** `Carrera CAS sobre REG-001 -> Cancelar=true | V1=false | V2=false (exactamente 1 ganador).`

### Analítica Paralela Fork/Join (1,500,000 registros · 12 núcleos)
- `Referencia Secuencial : 5.017 ms | Pref=300,000 | Reg=1,200,000 | Max=359s`
- `Fork/Join [umbral= 10,000]: 1.106 ms | Speedup: 4.54x | Igualdad: EXACTA`
- `Fork/Join [umbral= 50,000]: 1.235 ms | Speedup: 4.06x | Igualdad: EXACTA`
- `Fork/Join [umbral=150,000]: 1.220 ms | Speedup: 4.11x | Igualdad: EXACTA`

### Validación QR con ZXing + SHA-256 (`ServicioQR`)
- Archivo generado: `qrs\SEC-001.png`
- 5 escenarios verificados: `VALIDO`, `DUPLICADO`, `CANCELADO_O_NO_AUTORIZADO`, `INVALIDO_O_ALTERADO` (adulterado) e `INVALIDO_O_ALTERADO` (ilegible).

---

## 2. Pruebas de Persistencia Transaccional MySQL (`.\ejecutar.ps1 -Modo bd`)

- **20 hilos (40 solicitudes):** `Confirmadas (COMMIT): 40 | Rechazadas regla: 0 | Fallidas error: 0 | BD códigos únicos: 40/40 | Tiempo: 336.0 ms`
- **35 hilos (70 solicitudes):** `Confirmadas (COMMIT): 70 | Rechazadas regla: 0 | Fallidas error: 0 | BD códigos únicos: 70/70 | Tiempo: 254.2 ms`
- **50 hilos (115 solicitudes):** `Confirmadas (COMMIT): 100 | Rechazadas regla (409/503): 15 | Fallidas error: 0 | BD códigos únicos: 100/100 | Tiempo: 249.2 ms`
- **Rollback controlado:** `Falla SQL controlada revertida sin registros parciales: EXITOSO (0 residuos en BD)`
- **Estado SQL final:** `Total emitidos: 100 | Códigos únicos (DISTINCT): 100 | Último correlativo recuperable: 100 | GROUP BY estado: {EN_COLA=97, FINALIZADO=3}`
