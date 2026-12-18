package com.lnv.turnodigital;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Consumidor concurrente (ventanilla de atención) que extrae turnos de GestorColas
 * sin espera activa, valida atención preferencial y registra asignaciones y finalizaciones.
 */
public class VentanillaWorker implements Runnable {
    private final int idVentanilla;
    private final String nombreOperador;
    private final GestorColas gestorColas;
    private final ConcurrentHashMap<Integer, EstadoVentanilla> estadosVentanillas;
    private final ServicioNotificacion notificador;
    private final long tiempoAtencionMs;

    private final List<String> registroAsignaciones = Collections.synchronizedList(new ArrayList<>());
    private final List<String> registroFinalizaciones = Collections.synchronizedList(new ArrayList<>());
    private volatile boolean ejecutarMientrasHayaCola = false;
    private volatile boolean activo = true;

    public VentanillaWorker(
            int idVentanilla,
            String nombreOperador,
            GestorColas gestorColas,
            ConcurrentHashMap<Integer, EstadoVentanilla> estadosVentanillas,
            ServicioNotificacion notificador,
            long tiempoAtencionMs) {
        this.idVentanilla = idVentanilla;
        this.nombreOperador = nombreOperador;
        this.gestorColas = gestorColas;
        this.estadosVentanillas = estadosVentanillas;
        this.notificador = notificador;
        this.tiempoAtencionMs = tiempoAtencionMs;
        this.estadosVentanillas.put(idVentanilla, EstadoVentanilla.DISPONIBLE);
    }

    public void setEjecutarMientrasHayaCola(boolean soloHastaVaciar) {
        this.ejecutarMientrasHayaCola = soloHastaVaciar;
    }

    public void detener() {
        this.activo = false;
    }

    @Override
    public void run() {
        int ciclosVacios = 0;
        try {
            while (activo && !Thread.currentThread().isInterrupted()) {
                EstadoVentanilla estadoActual = estadosVentanillas.get(idVentanilla);
                if (estadoActual == EstadoVentanilla.PAUSA || estadoActual == EstadoVentanilla.DESHABILITADA) {
                    Thread.sleep(50);
                    continue;
                }

                NumeroDeTurno turno = gestorColas.obtenerSiguienteTurno(
                        150, GestorColas.areasPrimariasPorVentanilla(idVentanilla));
                if (turno == null) {
                    if (ejecutarMientrasHayaCola) {
                        ciclosVacios++;
                        if (ciclosVacios >= 2) {
                            break;
                        }
                    }
                    continue;
                }
                ciclosVacios = 0;

                estadosVentanillas.put(idVentanilla, EstadoVentanilla.LLAMANDO);
                notificador.difundirLlamado(idVentanilla, turno, false);
                registroAsignaciones.add(String.format("V%02d <- %s [%s]",
                        idVentanilla, turno.getCodigo(), turno.getPrioridad()));

                if (!gestorColas.iniciarAtencion(turno.getCodigo())) {
                    estadosVentanillas.put(idVentanilla, EstadoVentanilla.DISPONIBLE);
                    continue;
                }

                estadosVentanillas.put(idVentanilla, EstadoVentanilla.ATENDIENDO);
                if (tiempoAtencionMs > 0) {
                    Thread.sleep(tiempoAtencionMs);
                }

                if (gestorColas.finalizarAtencion(turno.getCodigo())) {
                    registroFinalizaciones.add(String.format("V%02d -> FIN %s",
                            idVentanilla, turno.getCodigo()));
                }
                estadosVentanillas.put(idVentanilla, EstadoVentanilla.DISPONIBLE);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            estadosVentanillas.putIfAbsent(idVentanilla, EstadoVentanilla.DISPONIBLE);
        }
    }

    public int getIdVentanilla() { return idVentanilla; }
    public String getNombreOperador() { return nombreOperador; }
    public List<String> getRegistroAsignaciones() { return List.copyOf(registroAsignaciones); }
    public List<String> getRegistroFinalizaciones() { return List.copyOf(registroFinalizaciones); }
}
