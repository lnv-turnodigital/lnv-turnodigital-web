package com.lnv.turnodigital;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Emisor atómico de turnos con AtomicInteger, exclusión mutua para reinicio diario
 * (ReentrantLock), prevención de duplicados por DNI (HTTP 409) y validación asíncrona
 * mediante CompletableFuture.
 */
public class GeneradorNumerosDeTurno {
    private static final DateTimeFormatter FECHA_COMPACTA = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final GestorColas gestorColas;
    private final AtomicInteger correlativo = new AtomicInteger(0);
    private final AtomicInteger totalEmitidos = new AtomicInteger(0);
    private final AtomicInteger totalRechazados503 = new AtomicInteger(0);
    private final AtomicInteger totalRechazados409 = new AtomicInteger(0);
    private final AtomicLong secuenciaCola = new AtomicLong(0);
    private final ReentrantLock lockReinicio = new ReentrantLock(true);

    private volatile boolean emisionPausada = false;

    public record ResultadoEmision(boolean ok, int statusHttp, NumeroDeTurno turno, String mensaje, String codigoExistente) {}

    public GeneradorNumerosDeTurno(GestorColas gestorColas) {
        this.gestorColas = gestorColas;
    }

    /**
     * Validación asíncrona compuesta previa a la emisión (CompletableFuture).
     */
    public CompletableFuture<Boolean> validarSolicitudAsync(String oficina, String tramite, String dni) {
        CompletableFuture<Boolean> validarOficina = CompletableFuture.supplyAsync(() ->
                oficina != null && !oficina.isBlank() && tramite != null && !tramite.isBlank());
        CompletableFuture<Boolean> validarCupo = CompletableFuture.supplyAsync(() ->
                !emisionPausada && gestorColas.getEnEspera() < GestorColas.CAPACIDAD_MAXIMA);

        return validarOficina
                .thenCombine(validarCupo, (ofOk, cupoOk) -> ofOk && cupoOk)
                .orTimeout(2, TimeUnit.SECONDS)
                .exceptionally(ex -> false);
    }

    public ResultadoEmision emitirNumeroDeTurno(
            String oficina,
            String tramite,
            String dni,
            PrioridadTurno prioridad,
            String motivoPrioridad) {

        if (emisionPausada) {
            totalRechazados503.incrementAndGet();
            return new ResultadoEmision(false, 503, null,
                    "Emisión pausada temporalmente por Supervisión.", null);
        }

        if (gestorColas.getEnEspera() >= GestorColas.CAPACIDAD_MAXIMA) {
            totalRechazados503.incrementAndGet();
            return new ResultadoEmision(false, 503, null,
                    "Cola llena (100/100). Intente en unos minutos.", null);
        }

        String dniLimpio = normalizarDni(dni);
        if (!dniLimpio.isEmpty()) {
            String existente = gestorColas.reservarDniActivo(dniLimpio);
            if (existente != null) {
                totalRechazados409.incrementAndGet();
                return new ResultadoEmision(false, 409, null,
                        "El DNI " + dniLimpio + " ya tiene un turno activo (" + existente + ").", existente);
            }
        }

        String prefijo = obtenerPrefijo(oficina);
        String fecha = LocalDate.now().format(FECHA_COMPACTA);

        NumeroDeTurno turno = gestorColas.encolarSiHayCupo(() -> {
            int num = correlativo.incrementAndGet();
            long orden = secuenciaCola.incrementAndGet();
            String codigo = String.format("%s-%03d", prefijo, num);
            String codigoCompleto = String.format("%s-%s-%03d", prefijo, fecha, num);
            return new NumeroDeTurno(
                    num,
                    orden,
                    codigo,
                    codigoCompleto,
                    oficina,
                    tramite,
                    dniLimpio,
                    prioridad,
                    motivoPrioridad,
                    Instant.now()
            );
        });

        if (turno == null) {
            gestorColas.liberarReservaDni(dniLimpio, "RESERVADO");
            totalRechazados503.incrementAndGet();
            return new ResultadoEmision(false, 503, null,
                    "Cola llena (100/100) al intentar encolar.", null);
        }

        totalEmitidos.incrementAndGet();
        return new ResultadoEmision(true, 201, turno, "Turno emitido correctamente.", null);
    }

    /**
     * Reinicia el correlativo diario bajo ReentrantLock solo si la emisión está detenida
     * y no hay turnos en espera ni en atención.
     */
    public boolean reiniciarCorrelativoDiario() {
        lockReinicio.lock();
        try {
            if (!emisionPausada || gestorColas.getEnEspera() > 0 || gestorColas.getTotalEnAtencion() > 0) {
                return false;
            }
            correlativo.set(0);
            totalEmitidos.set(0);
            totalRechazados503.set(0);
            totalRechazados409.set(0);
            secuenciaCola.set(0);
            gestorColas.limpiarParaReinicioDiario();
            return true;
        } finally {
            lockReinicio.unlock();
        }
    }

    public static String normalizarDni(String dni) {
        if (dni == null) return "";
        return dni.replaceAll("[^0-9A-Za-z]", "").trim().toUpperCase();
    }

    private static String obtenerPrefijo(String oficina) {
        if (oficina == null) return "GEN";
        String up = oficina.trim().toUpperCase();
        if (up.startsWith("SEC")) return "SEC";
        if (up.startsWith("TES")) return "TES";
        if (up.startsWith("REG")) return "REG";
        if (up.startsWith("BIE")) return "BIE";
        return up.length() >= 3 ? up.substring(0, 3) : up;
    }

    public void restaurarEstadoDesdeBD(int ultimoCorrelativo, long ultimaSecuenciaCola, int totalEmitidosBD, boolean pausada) {
        lockReinicio.lock();
        try {
            correlativo.set(Math.max(0, ultimoCorrelativo));
            secuenciaCola.set(Math.max(0L, ultimaSecuenciaCola));
            totalEmitidos.set(Math.max(0, totalEmitidosBD));
            this.emisionPausada = pausada;
        } finally {
            lockReinicio.unlock();
        }
    }

    public AtomicLong getSecuenciaCola() { return secuenciaCola; }
    public int getCorrelativoActual() { return correlativo.get(); }
    public int getTotalEmitidos() { return totalEmitidos.get(); }
    public int getTotalRechazados503() { return totalRechazados503.get(); }
    public int getTotalRechazados409() { return totalRechazados409.get(); }
    public boolean isEmisionPausada() { return emisionPausada; }
    public void setEmisionPausada(boolean emisionPausada) { this.emisionPausada = emisionPausada; }
}
