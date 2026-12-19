package com.lnv.turnodigital;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Cola compartida acotada (capacidad 100) con prioridad Preferencial/Regular,
 * política anti-inanición (máximo 3 preferenciales seguidos por 1 regular) y
 * control atómico de estados y DNI único por turno activo.
 */
public class GestorColas {
    public static final int CAPACIDAD_MAXIMA = 100;
    public static final int MAX_PREFERENCIALES_CONSECUTIVOS = 3;

    private static final Comparator<NumeroDeTurno> ORDEN_FIFO_POR_SECUENCIA =
            Comparator.comparingLong(NumeroDeTurno::getOrdenCola)
                    .thenComparingInt(NumeroDeTurno::getNumeroCorrelativo);

    private final ReentrantLock lockCola = new ReentrantLock(true);
    private final Condition hayTurnos = lockCola.newCondition();

    private final PriorityQueue<NumeroDeTurno> colaPreferencial = new PriorityQueue<>(ORDEN_FIFO_POR_SECUENCIA);
    private final PriorityQueue<NumeroDeTurno> colaRegular = new PriorityQueue<>(ORDEN_FIFO_POR_SECUENCIA);
    private int preferencialesSeguidos = 0;

    private final ConcurrentHashMap<String, EstadoTurno> estadosTurnos = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, NumeroDeTurno> registroTurnos = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> dniActivos = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> dispositivosActivos = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> codigoADispositivo = new ConcurrentHashMap<>();
    private final Set<String> codigosAtendidosUnicos = ConcurrentHashMap.newKeySet();

    private final AtomicInteger totalEnAtencion = new AtomicInteger(0);
    private final AtomicInteger totalAtendidos = new AtomicInteger(0);
    private final AtomicInteger totalCancelados = new AtomicInteger(0);
    private final AtomicInteger adelantosAntiInanicion = new AtomicInteger(0);

    public record ResultadoEncolado(boolean ok, int statusHttp, String mensaje, int posicion, String codigoExistente) {}

    /**
     * Reserva atómicamente un DNI si no posee un turno activo en curso.
     */
    public String reservarDniActivo(String dniNormalizado) {
        if (dniNormalizado == null || dniNormalizado.isEmpty()) {
            return null;
        }
        return dniActivos.putIfAbsent(dniNormalizado, "RESERVADO");
    }

    public void liberarReservaDni(String dniNormalizado, String esperado) {
        if (dniNormalizado != null && !dniNormalizado.isEmpty()) {
            dniActivos.remove(dniNormalizado, esperado);
        }
    }

    /**
     * Reserva atómicamente un dispositivo (Cookie HttpOnly) para impedir que un mismo navegador
     * genere múltiples turnos activos cambiando el DNI.
     */
    public String reservarDispositivoActivo(String deviceId) {
        if (deviceId == null || deviceId.isBlank()) {
            return null;
        }
        return dispositivosActivos.putIfAbsent(deviceId, "RESERVADO");
    }

    public void confirmarDispositivoActivo(String deviceId, String codigo) {
        if (deviceId != null && !deviceId.isBlank() && codigo != null && !codigo.isBlank()) {
            dispositivosActivos.put(deviceId, codigo);
            codigoADispositivo.put(codigo, deviceId);
        }
    }

    public void liberarDispositivoPorReserva(String deviceId, String esperado) {
        if (deviceId != null && !deviceId.isBlank()) {
            dispositivosActivos.remove(deviceId, esperado);
        }
    }

    public void liberarDispositivoPorCodigo(String codigo) {
        if (codigo == null || codigo.isBlank()) {
            return;
        }
        String dev = codigoADispositivo.remove(codigo);
        if (dev != null) {
            dispositivosActivos.remove(dev, codigo);
        }
    }

    public String getCodigoActivoPorDispositivo(String deviceId) {
        if (deviceId == null || deviceId.isBlank()) {
            return null;
        }
        String val = dispositivosActivos.get(deviceId);
        return (val == null || "RESERVADO".equals(val)) ? null : val;
    }

    /**
     * Verifica capacidad y fabrica/encola el turno de forma atómica bajo lockCola,
     * garantizando que los rechazos HTTP 503 nunca incrementen el correlativo.
     */
    public NumeroDeTurno encolarSiHayCupo(Supplier<NumeroDeTurno> fabricaTurno) {
        lockCola.lock();
        try {
            if (colaPreferencial.size() + colaRegular.size() >= CAPACIDAD_MAXIMA) {
                return null;
            }
            NumeroDeTurno turno = fabricaTurno.get();
            registroTurnos.put(turno.getCodigo(), turno);
            estadosTurnos.put(turno.getCodigo(), EstadoTurno.EN_COLA);
            if (!turno.getDni().isEmpty()) {
                dniActivos.put(turno.getDni(), turno.getCodigo());
            }
            if (turno.getPrioridad() == PrioridadTurno.PREFERENCIAL) {
                colaPreferencial.offer(turno);
            } else {
                colaRegular.offer(turno);
            }
            hayTurnos.signalAll();
            return turno;
        } finally {
            lockCola.unlock();
        }
    }

    public boolean encolarTurno(NumeroDeTurno turno) {
        return encolarSiHayCupo(() -> turno) != null;
    }

    public static Set<String> areasPrimariasPorVentanilla(int idVentanilla) {
        return switch (idVentanilla) {
            case 1 -> Set.of("SEC", "BIE");
            case 2 -> Set.of("TES");
            case 3 -> Set.of("REG");
            default -> Set.of();
        };
    }

    public static String mapearCodigoOficina(String oficina) {
        if (oficina == null) return "SEC";
        String up = oficina.trim().toUpperCase();
        if (up.startsWith("SEC")) return "SEC";
        if (up.startsWith("TES")) return "TES";
        if (up.startsWith("REG")) return "REG";
        if (up.startsWith("BIE")) return "BIE";
        return up.length() >= 3 ? up.substring(0, 3) : up;
    }

    /**
     * Extrae el siguiente turno respetando prioridad y política anti-inanición (3:1).
     */
    public NumeroDeTurno obtenerSiguienteTurno(long timeoutMs) throws InterruptedException {
        return obtenerSiguienteTurno(timeoutMs, Set.of());
    }

    /**
     * Extrae el siguiente turno priorizando:
     * 1) Regla anti-inanición 3:1 (si corresponde) y prioridad PREFERENCIAL (Ley 27408),
     * 2) Afinidad primaria con las áreas asignadas a la ventanilla,
     * 3) Apoyo polivalente a las demás oficinas si su área no tiene espera.
     */
    public NumeroDeTurno obtenerSiguienteTurno(long timeoutMs, Set<String> areasPrimarias) throws InterruptedException {
        long nanosRestantes = TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        lockCola.lockInterruptibly();
        try {
            while (true) {
                NumeroDeTurno candidato = extraerCandidatoConPolitica(areasPrimarias);
                if (candidato != null) {
                    if (estadosTurnos.replace(candidato.getCodigo(), EstadoTurno.EN_COLA, EstadoTurno.LLAMANDO)) {
                        totalEnAtencion.incrementAndGet();
                        return candidato;
                    }
                    // Si el turno fue cancelado concurrentemente, omitir e intentar el siguiente
                    continue;
                }
                if (nanosRestantes <= 0L) {
                    return null;
                }
                nanosRestantes = hayTurnos.awaitNanos(nanosRestantes);
            }
        } finally {
            lockCola.unlock();
        }
    }

    private NumeroDeTurno extraerCandidatoConPolitica(Set<String> areasPrimarias) {
        boolean hayPref = !colaPreferencial.isEmpty();
        boolean hayReg = !colaRegular.isEmpty();

        if (!hayPref && !hayReg) {
            return null;
        }
        if (hayPref && (!hayReg || preferencialesSeguidos < MAX_PREFERENCIALES_CONSECUTIVOS)) {
            preferencialesSeguidos++;
            return extraerPrimeroConAfinidad(colaPreferencial, areasPrimarias);
        }
        // Medida anti-inanición: tras 3 preferenciales seguidos, o si no hay preferenciales, avanza un regular
        if (hayPref && preferencialesSeguidos >= MAX_PREFERENCIALES_CONSECUTIVOS) {
            adelantosAntiInanicion.incrementAndGet();
        }
        preferencialesSeguidos = 0;
        return extraerPrimeroConAfinidad(colaRegular, areasPrimarias);
    }

    private static NumeroDeTurno extraerPrimeroConAfinidad(
            PriorityQueue<NumeroDeTurno> cola,
            Set<String> areasPrimarias) {
        if (cola.isEmpty()) {
            return null;
        }
        if (areasPrimarias == null || areasPrimarias.isEmpty()) {
            return cola.poll();
        }
        NumeroDeTurno mejorAfin = null;
        for (NumeroDeTurno t : cola) {
            if (areasPrimarias.contains(mapearCodigoOficina(t.getOficina()))) {
                if (mejorAfin == null || ORDEN_FIFO_POR_SECUENCIA.compare(t, mejorAfin) < 0) {
                    mejorAfin = t;
                }
            }
        }
        if (mejorAfin != null && cola.remove(mejorAfin)) {
            return mejorAfin;
        }
        // Apoyo polivalente: si su área primaria está vacía, atiende el más antiguo de otra área
        return cola.poll();
    }

    public boolean iniciarAtencion(String codigo) {
        return estadosTurnos.replace(codigo, EstadoTurno.LLAMANDO, EstadoTurno.ATENDIENDO);
    }

    public boolean finalizarAtencion(String codigo) {
        boolean transicion = estadosTurnos.replace(codigo, EstadoTurno.ATENDIENDO, EstadoTurno.FINALIZADO);
        if (!transicion) {
            return false;
        }
        if (!codigosAtendidosUnicos.add(codigo)) {
            throw new IllegalStateException("Doble finalización detectada para " + codigo);
        }
        totalEnAtencion.decrementAndGet();
        totalAtendidos.incrementAndGet();

        NumeroDeTurno turno = registroTurnos.get(codigo);
        if (turno != null && !turno.getDni().isEmpty()) {
            dniActivos.remove(turno.getDni(), codigo);
        }
        liberarDispositivoPorCodigo(codigo);
        return true;
    }

    /**
     * Cancelación concurrente segura desde estado EN_COLA (carrera CAS contra VentanillaWorker).
     */
    public boolean cancelarTurnoEnCola(String codigo) {
        lockCola.lock();
        try {
            if (!estadosTurnos.replace(codigo, EstadoTurno.EN_COLA, EstadoTurno.CANCELADO)) {
                return false;
            }
            colaPreferencial.removeIf(t -> t.getCodigo().equals(codigo));
            colaRegular.removeIf(t -> t.getCodigo().equals(codigo));
            totalCancelados.incrementAndGet();

            NumeroDeTurno turno = registroTurnos.get(codigo);
            if (turno != null && !turno.getDni().isEmpty()) {
                dniActivos.remove(turno.getDni(), codigo);
            }
            liberarDispositivoPorCodigo(codigo);
            return true;
        } finally {
            lockCola.unlock();
        }
    }

    /**
     * Cancela un turno que estaba LLAMANDO o ATENDIENDO en ventanilla.
     */
    public boolean cancelarTurnoEnVentanilla(String codigo) {
        boolean transicion = estadosTurnos.replace(codigo, EstadoTurno.LLAMANDO, EstadoTurno.CANCELADO)
                || estadosTurnos.replace(codigo, EstadoTurno.ATENDIENDO, EstadoTurno.CANCELADO);
        if (!transicion) {
            return false;
        }
        totalEnAtencion.decrementAndGet();
        totalCancelados.incrementAndGet();

        NumeroDeTurno turno = registroTurnos.get(codigo);
        if (turno != null && !turno.getDni().isEmpty()) {
            dniActivos.remove(turno.getDni(), codigo);
        }
        liberarDispositivoPorCodigo(codigo);
        return true;
    }

    /**
     * Si el estudiante no acredita condición preferencial en ventanilla,
     * se reclasifica a REGULAR y regresa a la cola regular.
     */
    public boolean reclasificarARegular(String codigo, AtomicLong secuenciaCola) {
        lockCola.lock();
        try {
            NumeroDeTurno actual = registroTurnos.get(codigo);
            if (actual == null || actual.getPrioridad() != PrioridadTurno.PREFERENCIAL) {
                return false;
            }
            boolean desdeVentanilla = estadosTurnos.replace(codigo, EstadoTurno.LLAMANDO, EstadoTurno.EN_COLA)
                    || estadosTurnos.replace(codigo, EstadoTurno.ATENDIENDO, EstadoTurno.EN_COLA);
            if (!desdeVentanilla) {
                return false;
            }
            totalEnAtencion.decrementAndGet();
            NumeroDeTurno regular = actual.reclasificadoARegular(secuenciaCola.incrementAndGet());
            registroTurnos.put(codigo, regular);
            colaRegular.offer(regular);
            hayTurnos.signalAll();
            return true;
        } finally {
            lockCola.unlock();
        }
    }

    public int getEnEspera() {
        lockCola.lock();
        try {
            return colaPreferencial.size() + colaRegular.size();
        } finally {
            lockCola.unlock();
        }
    }

    public List<NumeroDeTurno> getSnapshotColaOrdenada() {
        lockCola.lock();
        try {
            List<NumeroDeTurno> lista = new ArrayList<>();
            List<NumeroDeTurno> prefs = new ArrayList<>(colaPreferencial);
            prefs.sort(ORDEN_FIFO_POR_SECUENCIA);
            List<NumeroDeTurno> regs = new ArrayList<>(colaRegular);
            regs.sort(ORDEN_FIFO_POR_SECUENCIA);
            lista.addAll(prefs);
            lista.addAll(regs);
            return lista;
        } finally {
            lockCola.unlock();
        }
    }

    public EstadoTurno getEstadoTurno(String codigo) {
        return estadosTurnos.get(codigo);
    }

    public NumeroDeTurno getTurno(String codigo) {
        return registroTurnos.get(codigo);
    }

    public String getCodigoActivoPorDni(String dniNormalizado) {
        return dniActivos.get(dniNormalizado);
    }

    public int getTotalEnAtencion() { return totalEnAtencion.get(); }
    public int getTotalAtendidos() { return totalAtendidos.get(); }
    public int getTotalCancelados() { return totalCancelados.get(); }
    public int getAdelantosAntiInanicion() { return adelantosAntiInanicion.get(); }
    public int getUnicosAtendidos() { return codigosAtendidosUnicos.size(); }

    public boolean verificarInvariante(int totalEmitidos) {
        int suma = getEnEspera() + totalEnAtencion.get() + totalAtendidos.get() + totalCancelados.get();
        return totalEmitidos == suma;
    }

    public void restaurarTurnoDesdeBD(NumeroDeTurno turno, EstadoTurno estado) {
        lockCola.lock();
        try {
            registroTurnos.put(turno.getCodigo(), turno);
            estadosTurnos.put(turno.getCodigo(), estado);
            switch (estado) {
                case EN_COLA -> {
                    if (turno.getPrioridad() == PrioridadTurno.PREFERENCIAL) {
                        colaPreferencial.offer(turno);
                    } else {
                        colaRegular.offer(turno);
                    }
                    if (!turno.getDni().isEmpty()) {
                        dniActivos.put(turno.getDni(), turno.getCodigo());
                    }
                }
                case LLAMANDO, ATENDIENDO -> {
                    totalEnAtencion.incrementAndGet();
                    if (!turno.getDni().isEmpty()) {
                        dniActivos.put(turno.getDni(), turno.getCodigo());
                    }
                }
                case FINALIZADO -> {
                    codigosAtendidosUnicos.add(turno.getCodigo());
                    totalAtendidos.incrementAndGet();
                }
                case CANCELADO -> totalCancelados.incrementAndGet();
            }
        } finally {
            lockCola.unlock();
        }
    }

    public void limpiarParaReinicioDiario() {
        lockCola.lock();
        try {
            colaPreferencial.clear();
            colaRegular.clear();
            estadosTurnos.clear();
            registroTurnos.clear();
            dniActivos.clear();
            dispositivosActivos.clear();
            codigoADispositivo.clear();
            codigosAtendidosUnicos.clear();
            preferencialesSeguidos = 0;
            totalEnAtencion.set(0);
            totalAtendidos.set(0);
            totalCancelados.set(0);
            adelantosAntiInanicion.set(0);
        } finally {
            lockCola.unlock();
        }
    }
}
