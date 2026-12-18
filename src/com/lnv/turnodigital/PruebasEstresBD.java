package com.lnv.turnodigital;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Hito 5 (Semanas 14 y 15):
 * Pruebas reproducibles de estrés con 20 a 50 hilos simultáneos contra MySQL,
 * verificación de transacciones (commit / rollback controlado) y consultas SQL de estado final.
 */
public class PruebasEstresBD {

    public static void main(String[] args) throws Exception {
        ConfiguracionBD config = ConfiguracionBD.cargar();
        RepositorioMySQL repo = new RepositorioMySQL(config);

        System.out.println("====================================================================");
        System.out.println(" HITO 5 · PERSISTENCIA MYSQL + PRUEBAS DE ESTRÉS (20 A 50 HILOS)");
        System.out.println("====================================================================");

        if (!repo.probarConexion()) {
            try {
                repo.inicializarEsquemaDesdeSql();
            } catch (Exception ex) {
                System.err.println("[AVISO] No se pudo conectar a MySQL en " + config.getUrl());
                System.err.println("Asegúrate de iniciar el servicio MySQL en XAMPP Control Panel y vuelve a ejecutar:");
                System.err.println("  .\\ejecutar.ps1 -Modo bd");
                System.err.println("Detalle técnico: " + ex.getMessage());
                System.exit(2);
                return;
            }
        } else {
            repo.inicializarEsquemaDesdeSql();
        }

        // Ejecutar cargas progresivas exigidas por la guía: 20, 35 y 50 hilos simultáneos
        ejecutarCargaBD(repo, 20, 40, false);
        ejecutarCargaBD(repo, 35, 70, false);
        ejecutarCargaBD(repo, 50, 115, true); // 115 solicitudes: 100 admitidas + 15 rechazadas por regla (503/409)

        // Prueba obligatoria de falla controlada que provoque ROLLBACK
        String marca = "MARCA-ROLLBACK-" + System.currentTimeMillis();
        boolean rollbackOk = repo.probarFallaControladaConRollback(marca);
        System.out.println("\n[ROLLBACK CONTROLADO] Falla SQL controlada revertida sin registros parciales: "
                + (rollbackOk ? "EXITOSO (0 residuos en BD)" : "FALLO"));
        if (!rollbackOk) {
            throw new AssertionError("No se verificó el rollback controlado en MySQL.");
        }

        var resumenFinal = repo.consultarResumenEstadoBD();
        System.out.println("\n[ESTADO FINAL SQL EN MYSQL]");
        System.out.println("  Total emitidos en tabla turnos : " + resumenFinal.totalEmitidos());
        System.out.println("  Códigos únicos (DISTINCT)      : " + resumenFinal.codigosUnicos());
        System.out.println("  Último correlativo recuperable : " + resumenFinal.ultimoCorrelativoSesion());
        System.out.println("  Conteo GROUP BY estado         : " + resumenFinal.porEstado());
        System.out.println("====================================================================");
    }

    private static void ejecutarCargaBD(
            RepositorioMySQL repo,
            int numHilos,
            int totalSolicitudes,
            boolean incluirDuplicadosDni) throws Exception {

        repo.limpiarDatosPrueba();
        GestorColas gestor = new GestorColas();
        GeneradorNumerosDeTurno generador = new GeneradorNumerosDeTurno(gestor);
        ServicioNotificacion notificador = new ServicioNotificacion();
        ConcurrentHashMap<Integer, EstadoVentanilla> estadosVent = new ConcurrentHashMap<>();

        AtomicInteger enviadas = new AtomicInteger(0);
        AtomicInteger confirmadas = new AtomicInteger(0);
        AtomicInteger rechazadasRegla = new AtomicInteger(0);
        AtomicInteger fallidasError = new AtomicInteger(0);

        CountDownLatch partida = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(numHilos);
        List<Future<?>> futuros = new ArrayList<>();

        long t0 = System.nanoTime();
        for (int i = 0; i < totalSolicitudes; i++) {
            final int idx = i;
            futuros.add(pool.submit(() -> {
                partida.await();
                enviadas.incrementAndGet();
                try {
                    PrioridadTurno prio = (idx % 5 == 0) ? PrioridadTurno.PREFERENCIAL : PrioridadTurno.REGULAR;
                    // En la prueba de 50 hilos forzamos 5 DNIs repetidos para validar HTTP 409 bajo contención real
                    String dni = (incluirDuplicadosDni && idx >= 5 && idx < 10)
                            ? String.valueOf(79000000 + (idx - 5))
                            : String.valueOf(79000000 + idx);

                    var em = generador.emitirNumeroDeTurno("SEC", "Trámite carga #" + idx, dni, prio, "Adulto mayor");
                    if (!em.ok()) {
                        rechazadasRegla.incrementAndGet();
                        return null;
                    }

                    boolean guardado = repo.registrarEmisionTransaccional(em.turno(), "QR-" + em.turno().getCodigo());
                    if (guardado) {
                        confirmadas.incrementAndGet();
                    } else {
                        rechazadasRegla.incrementAndGet();
                    }
                } catch (Exception ex) {
                    if (fallidasError.incrementAndGet() <= 3) {
                        System.err.println("  [Error BD hilo] " + ex.getMessage());
                    }
                }
                return null;
            }));
        }

        partida.countDown();
        for (Future<?> f : futuros) {
            f.get(30, TimeUnit.SECONDS);
        }
        pool.shutdown();
        pool.awaitTermination(15, TimeUnit.SECONDS);

        // Procesar un lote de turnos en 3 ventanillas reflejando transacciones LLAMANDO -> ATENDIENDO -> FINALIZADO
        int atendidosBD = 0;
        for (int v = 1; v <= 3; v++) {
            estadosVent.put(v, EstadoVentanilla.DISPONIBLE);
            NumeroDeTurno t = gestor.obtenerSiguienteTurno(50);
            if (t != null) {
                repo.actualizarEstadoTurnoTransaccional(t.getCodigo(), EstadoTurno.LLAMANDO, v, null, null, null);
                notificador.difundirLlamado(v, t, false);
                if (gestor.iniciarAtencion(t.getCodigo())) {
                    String estPrio = t.getPrioridad() == PrioridadTurno.PREFERENCIAL ? "VALIDADO" : "NO_APLICA";
                    repo.actualizarEstadoTurnoTransaccional(t.getCodigo(), EstadoTurno.ATENDIENDO, v, null, estPrio, null);
                    if (gestor.finalizarAtencion(t.getCodigo())) {
                        repo.actualizarEstadoTurnoTransaccional(t.getCodigo(), EstadoTurno.FINALIZADO, v, null, estPrio, null);
                        atendidosBD++;
                    }
                }
            }
        }

        double ms = (System.nanoTime() - t0) / 1_000_000.0;
        var resumen = repo.consultarResumenEstadoBD();

        System.out.printf("%n[CARGA BD · %d HILOS · %d SOLICITUDES]%n", numHilos, totalSolicitudes);
        System.out.printf("  Enviadas: %d | Confirmadas (COMMIT): %d | Rechazadas regla (409/503): %d | Fallidas error: %d%n",
                enviadas.get(), confirmadas.get(), rechazadasRegla.get(), fallidasError.get());
        System.out.printf("  Atenciones cerradas con COMMIT en BD: %d | Tiempo: %.1f ms | BD códigos únicos: %d/%d%n",
                atendidosBD, ms, resumen.codigosUnicos(), resumen.totalEmitidos());

        if (fallidasError.get() != 0 || resumen.codigosUnicos() != resumen.totalEmitidos()
                || resumen.totalEmitidos() != confirmadas.get()) {
            throw new AssertionError("Inconsistencia detectada en carga BD de " + numHilos + " hilos.");
        }
    }
}
