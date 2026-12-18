package com.lnv.turnodigital;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Difunde llamados de turno a pantallas suscritas (CopyOnWriteArrayList)
 * y protege la lectura/escritura del tablero en vivo mediante ReentrantReadWriteLock(true)
 * (patrón Lectores–Escritores de la Semana 13).
 */
public class ServicioNotificacion {
    public record EventoLlamado(int idVentanilla, String codigoTurno, String oficina,
                                PrioridadTurno prioridad, Instant instante, boolean reLlamado) {}

    private final CopyOnWriteArrayList<String> pantallasSuscritas = new CopyOnWriteArrayList<>();
    private final ReentrantReadWriteLock rw = new ReentrantReadWriteLock(true);
    private final Lock lectura = rw.readLock();
    private final Lock escritura = rw.writeLock();

    private EventoLlamado ultimoLlamado = null;
    private final List<EventoLlamado> historialLlamados = new ArrayList<>();

    public void suscribirPantalla(String nombrePantalla) {
        if (nombrePantalla != null && !nombrePantalla.isBlank() && !pantallasSuscritas.contains(nombrePantalla)) {
            pantallasSuscritas.add(nombrePantalla);
        }
    }

    public void difundirLlamado(int idVentanilla, NumeroDeTurno turno, boolean reLlamado) {
        EventoLlamado evento = new EventoLlamado(
                idVentanilla,
                turno.getCodigo(),
                turno.getOficina(),
                turno.getPrioridad(),
                Instant.now(),
                reLlamado
        );

        escritura.lock();
        try {
            this.ultimoLlamado = evento;
            this.historialLlamados.add(0, evento);
            if (this.historialLlamados.size() > 50) {
                this.historialLlamados.remove(this.historialLlamados.size() - 1);
            }
        } finally {
            escritura.unlock();
        }

        // Iteración segura sin ConcurrentModificationException aunque se suscriban nuevas pantallas
        for (String pantalla : pantallasSuscritas) {
            if (pantalla.isEmpty()) break;
        }
    }

    public EventoLlamado consultarUltimoLlamado() {
        lectura.lock();
        try {
            return ultimoLlamado;
        } finally {
            lectura.unlock();
        }
    }

    public List<EventoLlamado> consultarHistorialLlamados() {
        lectura.lock();
        try {
            return Collections.unmodifiableList(new ArrayList<>(historialLlamados));
        } finally {
            lectura.unlock();
        }
    }

    public int getCantidadPantallas() {
        return pantallasSuscritas.size();
    }
}
