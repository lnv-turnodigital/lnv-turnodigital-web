package com.lnv.turnodigital;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Modelo inmutable de un turno emitido. Al ser final e inmutable, puede viajar
 * de forma segura entre hilos productores y consumidores sin condiciones de carrera.
 */
public final class NumeroDeTurno {
    private static final DateTimeFormatter HORA_FMT =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final int numeroCorrelativo;
    private final long ordenCola;
    private final String codigo;
    private final String codigoCompleto;
    private final String oficina;
    private final String tramite;
    private final String dni;
    private final PrioridadTurno prioridad;
    private final String motivoPrioridad;
    private final Instant horaEmision;

    public NumeroDeTurno(
            int numeroCorrelativo,
            long ordenCola,
            String codigo,
            String codigoCompleto,
            String oficina,
            String tramite,
            String dni,
            PrioridadTurno prioridad,
            String motivoPrioridad,
            Instant horaEmision) {
        this.numeroCorrelativo = numeroCorrelativo;
        this.ordenCola = ordenCola;
        this.codigo = codigo;
        this.codigoCompleto = codigoCompleto;
        this.oficina = oficina;
        this.tramite = tramite;
        this.dni = dni == null ? "" : dni;
        this.prioridad = prioridad == null ? PrioridadTurno.REGULAR : prioridad;
        this.motivoPrioridad = motivoPrioridad == null ? "" : motivoPrioridad;
        this.horaEmision = horaEmision == null ? Instant.now() : horaEmision;
    }

    public int getNumeroCorrelativo() { return numeroCorrelativo; }
    public long getOrdenCola() { return ordenCola; }
    public String getCodigo() { return codigo; }
    public String getCodigoCompleto() { return codigoCompleto; }
    public String getOficina() { return oficina; }
    public String getTramite() { return tramite; }
    public String getDni() { return dni; }
    public PrioridadTurno getPrioridad() { return prioridad; }
    public String getMotivoPrioridad() { return motivoPrioridad; }
    public Instant getHoraEmision() { return horaEmision; }

    public String getHoraFormateada() {
        return HORA_FMT.format(horaEmision);
    }

    public NumeroDeTurno reclasificadoARegular(long nuevoOrdenCola) {
        return new NumeroDeTurno(
                this.numeroCorrelativo,
                nuevoOrdenCola,
                this.codigo,
                this.codigoCompleto,
                this.oficina,
                this.tramite,
                this.dni,
                PrioridadTurno.REGULAR,
                "",
                this.horaEmision
        );
    }

    @Override
    public String toString() {
        return String.format("%s [%s] (%s - %s | DNI:%s | %s)",
                codigo,
                prioridad,
                oficina,
                tramite,
                dni.isEmpty() ? "N/A" : dni,
                getHoraFormateada());
    }
}
