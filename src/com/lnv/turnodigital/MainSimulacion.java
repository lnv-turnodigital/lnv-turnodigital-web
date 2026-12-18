package com.lnv.turnodigital;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;

/**
 * Orquestador de pruebas verificables para Entregable 2 y Entregable 3 (Equipo 03):
 * 1) Escenario Grupo 03: 20 tickets con prioridad y anti-inanición en 3 ventanillas.
 * 2) Prueba de estrés: 16 hilos productores, 100 solicitudes + saturación 503 + duplicado DNI 409.
 * 3) Carrera atómica CAS: Cancelación vs. Ventanillas.
 * 4) Hito 3 (Semana 12): Benchmark Fork/Join vs. Secuencial.
 * 5) Hito 4 (Semana 13): Generación y lectura real de códigos QR con ZXing.
 */
public class MainSimulacion {

    public static void main(String[] args) throws Exception {
        System.out.println("====================================================================");
        System.out.println(" LNV TURNO DIGITAL · EQUIPO 03 · NÚCLEO CONCURRENTE JAVA 21");
        System.out.println("====================================================================");

        ejecutarEscenarioGrupo03();
        ejecutarPruebaEstres100();
        ejecutarCarreraCancelarVsLlamar();
        EstadisticasForkJoin.ejecutarComparativa(1_500_000);
        ejecutarPruebaIntegracionQR();

        System.out.println("====================================================================");
        System.out.println(" TODAS LAS VALIDACIONES CONCURRENTES FINALIZARON CORRECTAMENTE.");
        System.out.println("====================================================================");
    }

    private static void ejecutarEscenarioGrupo03() throws Exception {
        System.out.println("\n[1] ESCENARIO EQUIPO 03 · 20 TICKETS CON PRIORIDAD + ANTI-INANICIÓN (3:1)");
        GestorColas gestor = new GestorColas();
        GeneradorNumerosDeTurno generador = new GeneradorNumerosDeTurno(gestor);
        ServicioNotificacion notificador = new ServicioNotificacion();
        notificador.suscribirPantalla("TV-HallPrincipal");
        ConcurrentHashMap<Integer, EstadoVentanilla> estadosVentanillas = new ConcurrentHashMap<>();

        String[] oficinas = {"Secretaría Académica", "Tesorería", "Registros Académicos", "Bienestar Estudiantil"};
        String[] tramites = {"Constancia de estudios", "Pago de matrícula", "Convalidación", "Beca socioeconómica"};

        // Creamos 20 tickets: 10 preferenciales y 10 regulares con DNI únicos
        for (int i = 1; i <= 20; i++) {
            PrioridadTurno prio = (i <= 10) ? PrioridadTurno.PREFERENCIAL : PrioridadTurno.REGULAR;
            String motivo = (prio == PrioridadTurno.PREFERENCIAL) ? "Adulto mayor / Preferencial" : "";
            String dni = String.valueOf(70000000 + i);
            var res = generador.emitirNumeroDeTurno(oficinas[i % 4], tramites[i % 4], dni, prio, motivo);
            if (!res.ok()) {
                throw new IllegalStateException("Fallo inesperado al emitir ticket " + i);
            }
        }

        List<VentanillaWorker> workers = List.of(
                new VentanillaWorker(1, "Sra. Marisol Quispe", gestor, estadosVentanillas, notificador, 25),
                new VentanillaWorker(2, "Sr. Ricardo Huamán", gestor, estadosVentanillas, notificador, 30),
                new VentanillaWorker(3, "Srta. Carla Salazar", gestor, estadosVentanillas, notificador, 20)
        );
        workers.forEach(w -> w.setEjecutarMientrasHayaCola(true));

        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            List<Future<?>> futuros = new ArrayList<>();
            for (VentanillaWorker w : workers) {
                futuros.add(pool.submit(w));
            }
            for (Future<?> f : futuros) {
                f.get(15, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdown();
            pool.awaitTermination(10, TimeUnit.SECONDS);
        }

        System.out.println("Emitidos: " + generador.getTotalEmitidos()
                + " | Atendidos únicos: " + gestor.getUnicosAtendidos()
                + " | Adelantos anti-inanición (3:1): " + gestor.getAdelantosAntiInanicion()
                + " | Cola final: " + gestor.getEnEspera());
        for (VentanillaWorker w : workers) {
            System.out.println("  Ventanilla 0" + w.getIdVentanilla() + " asignó (" + w.getRegistroAsignaciones().size() + "): " + w.getRegistroAsignaciones());
        }
        if (gestor.getUnicosAtendidos() != 20 || !gestor.verificarInvariante(20)) {
            throw new AssertionError("No se cumplió la invariante de 20 tickets únicos.");
        }
        System.out.println("Validación Equipo 03: INVARIANTE VERIFICADA (20/20 únicos, afinidad por área + apoyo polivalente sin inanición).");

        // Verificación puntual del orden: Preferencial > Regular de su área > Regular de apoyo polivalente
        GestorColas gOrden = new GestorColas();
        GeneradorNumerosDeTurno genOrden = new GeneradorNumerosDeTurno(gOrden);
        genOrden.emitirNumeroDeTurno("Secretaría Académica", "Constancia", "71000001", PrioridadTurno.REGULAR, "");
        genOrden.emitirNumeroDeTurno("Tesorería", "Matrícula", "71000002", PrioridadTurno.REGULAR, "");
        genOrden.emitirNumeroDeTurno("Registros Académicos", "Convalidación", "71000003", PrioridadTurno.PREFERENCIAL, "Discapacidad");
        var p1 = gOrden.obtenerSiguienteTurno(50, GestorColas.areasPrimariasPorVentanilla(2)); // V2 (TES): 1ro Preferencial (REG-003)
        var p2 = gOrden.obtenerSiguienteTurno(50, GestorColas.areasPrimariasPorVentanilla(2)); // V2 (TES): 2do su área (TES-002) aunque SEC-001 llegó antes
        var p3 = gOrden.obtenerSiguienteTurno(50, GestorColas.areasPrimariasPorVentanilla(2)); // V2 (TES): 3ro apoyo polivalente (SEC-001)
        if (p1 == null || p2 == null || p3 == null
                || !p1.getCodigo().startsWith("REG")
                || !p2.getCodigo().startsWith("TES")
                || !p3.getCodigo().startsWith("SEC")) {
            throw new AssertionError("Falló orden Preferencial -> Afinidad de área -> Apoyo polivalente.");
        }
        System.out.println("Orden verificado en V02 (TES): 1° " + p1.getCodigo() + " [PREF] -> 2° " + p2.getCodigo() + " [Afinidad TES] -> 3° " + p3.getCodigo() + " [Apoyo SEC].");
    }

    private static void ejecutarPruebaEstres100() throws Exception {
        System.out.println("\n[2] PRUEBA DE ESTRÉS · 16 PRODUCTORES (110 REQ -> TOPE 100) + VALIDACIÓN DNI (409)");
        GestorColas gestor = new GestorColas();
        GeneradorNumerosDeTurno generador = new GeneradorNumerosDeTurno(gestor);
        ServicioNotificacion notificador = new ServicioNotificacion();
        notificador.suscribirPantalla("TV-HallPrincipal");
        ConcurrentHashMap<Integer, EstadoVentanilla> estadosVentanillas = new ConcurrentHashMap<>();

        // Validación asíncrona compuesta con CompletableFuture
        boolean preValidacion = generador.validarSolicitudAsync("SEC", "Constancia", "74819203").get();
        if (!preValidacion) {
            throw new AssertionError("Falló prevalidación CompletableFuture.");
        }

        // Prueba explícita de DNI duplicado (HTTP 409) antes del llenado masivo
        var primero = generador.emitirNumeroDeTurno("SEC", "Certificado de notas", "74819203", PrioridadTurno.REGULAR, "");
        var duplicado = generador.emitirNumeroDeTurno("TES", "Pago de matrícula", "74819203", PrioridadTurno.REGULAR, "");
        if (!primero.ok() || duplicado.statusHttp() != 409) {
            throw new AssertionError("No se bloqueó correctamente el DNI duplicado con HTTP 409.");
        }

        // 16 hilos productores disparando 109 solicitudes más (total 110 -> 100 admitidos y 10 HTTP 503)
        final int totalAdicionales = 109;
        CountDownLatch inicioSimultaneo = new CountDownLatch(1);
        ExecutorService poolProd = Executors.newFixedThreadPool(16);
        List<Future<GeneradorNumerosDeTurno.ResultadoEmision>> resultados = new ArrayList<>();

        long t0 = System.nanoTime();
        for (int i = 0; i < totalAdicionales; i++) {
            final int idx = i;
            Callable<GeneradorNumerosDeTurno.ResultadoEmision> tarea = () -> {
                inicioSimultaneo.await();
                PrioridadTurno prio = (idx % 5 == 0) ? PrioridadTurno.PREFERENCIAL : PrioridadTurno.REGULAR;
                String dni = String.valueOf(80000000 + idx);
                return generador.emitirNumeroDeTurno("SEC", "Trámite #" + idx, dni, prio, "Discapacidad");
            };
            resultados.add(poolProd.submit(tarea));
        }

        inicioSimultaneo.countDown();
        int ok201 = 1; // ya emitimos 1 primero
        int rej503 = 0;
        for (Future<GeneradorNumerosDeTurno.ResultadoEmision> f : resultados) {
            var r = f.get(10, TimeUnit.SECONDS);
            if (r.ok()) ok201++;
            else if (r.statusHttp() == 503) rej503++;
        }
        poolProd.shutdown();
        poolProd.awaitTermination(10, TimeUnit.SECONDS);

        // Ahora 3 ventanillas consumen los 100 turnos en paralelo
        List<VentanillaWorker> workers = List.of(
                new VentanillaWorker(1, "Op 1", gestor, estadosVentanillas, notificador, 10),
                new VentanillaWorker(2, "Op 2", gestor, estadosVentanillas, notificador, 10),
                new VentanillaWorker(3, "Op 3", gestor, estadosVentanillas, notificador, 10)
        );
        workers.forEach(w -> w.setEjecutarMientrasHayaCola(true));
        ExecutorService poolCons = Executors.newFixedThreadPool(3);
        try {
            List<Future<?>> fs = new ArrayList<>();
            for (VentanillaWorker w : workers) fs.add(poolCons.submit(w));
            for (Future<?> f : fs) f.get(30, TimeUnit.SECONDS);
        } finally {
            poolCons.shutdown();
            poolCons.awaitTermination(15, TimeUnit.SECONDS);
        }
        double ms = (System.nanoTime() - t0) / 1_000_000.0;

        System.out.printf("Admitidos (201): %d | Rechazados cota 100 (503): %d | Bloqueados DNI (409): %d | Correlativo: %d | Tiempo: %.1f ms%n",
                ok201, rej503, generador.getTotalRechazados409(), generador.getCorrelativoActual(), ms);
        if (ok201 != 100 || rej503 != 10 || generador.getCorrelativoActual() != 100
                || gestor.getUnicosAtendidos() != 100 || !gestor.verificarInvariante(100)) {
            throw new AssertionError("Invariante de estrés 100 incumplida.");
        }

        // Verificar reinicio diario seguro bajo ReentrantLock con emisión pausada y cola en 0
        generador.setEmisionPausada(true);
        boolean reiniciado = generador.reiniciarCorrelativoDiario();
        generador.setEmisionPausada(false);
        if (!reiniciado || generador.getCorrelativoActual() != 0) {
            throw new AssertionError("Falló el reinicio diario bajo ReentrantLock.");
        }
        System.out.println("Reinicio diario (ReentrantLock): EXITOSO (correlativo restablecido a 000).");
    }

    private static void ejecutarCarreraCancelarVsLlamar() throws Exception {
        System.out.println("\n[3] CARRERA ATÓMICA CAS · CANCELAR VS. LLAMAR EN 2 VENTANILLAS");
        GestorColas gestor = new GestorColas();
        GeneradorNumerosDeTurno generador = new GeneradorNumerosDeTurno(gestor);
        var em = generador.emitirNumeroDeTurno("REG", "Reserva de matrícula", "71234567", PrioridadTurno.REGULAR, "");
        String codigo = em.turno().getCodigo();

        CountDownLatch partida = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            Future<Boolean> fCancelar = pool.submit(() -> {
                partida.await();
                return gestor.cancelarTurnoEnCola(codigo);
            });
            Future<NumeroDeTurno> fVent1 = pool.submit(() -> {
                partida.await();
                return gestor.obtenerSiguienteTurno(100);
            });
            Future<NumeroDeTurno> fVent2 = pool.submit(() -> {
                partida.await();
                return gestor.obtenerSiguienteTurno(100);
            });

            partida.countDown();
            boolean cancelo = fCancelar.get(5, TimeUnit.SECONDS);
            NumeroDeTurno v1 = fVent1.get(5, TimeUnit.SECONDS);
            NumeroDeTurno v2 = fVent2.get(5, TimeUnit.SECONDS);

            int ganadores = (cancelo ? 1 : 0) + (v1 != null ? 1 : 0) + (v2 != null ? 1 : 0);
            if (ganadores != 1) {
                throw new AssertionError("Colisión detectada en carrera CAS: ganadores=" + ganadores);
            }
            System.out.println("Carrera CAS sobre " + codigo + " -> Cancelar=" + cancelo
                    + " | V1=" + (v1 != null) + " | V2=" + (v2 != null) + " (exactamente 1 ganador).");
        } finally {
            pool.shutdownNow();
        }
    }

    private static void ejecutarPruebaIntegracionQR() throws Exception {
        System.out.println("\n[4] HITO 4 (ZXING QR JAVA 21) · GENERACIÓN, LECTURA Y VALIDACIÓN CONCURRENTE");
        GestorColas gestor = new GestorColas();
        GeneradorNumerosDeTurno generador = new GeneradorNumerosDeTurno(gestor);
        ServicioQR servicioQR = new ServicioQR(Path.of("qrs"));

        var e1 = generador.emitirNumeroDeTurno("SEC", "Constancia de estudios", "72941058", PrioridadTurno.PREFERENCIAL, "Gestante");
        var e2 = generador.emitirNumeroDeTurno("TES", "Pago de matrícula", "74819203", PrioridadTurno.REGULAR, "");

        Path png1 = servicioQR.generarQR(e1.turno());
        Path png2 = servicioQR.generarQR(e2.turno());
        gestor.cancelarTurnoEnCola(e2.turno().getCodigo());

        // 1) Lectura válida real desde PNG
        var rValido = servicioQR.leerYValidarArchivo(png1, gestor);
        // 2) Lectura duplicada del mismo QR
        var rDuplicado = servicioQR.leerYValidarArchivo(png1, gestor);
        // 3) Lectura de turno cancelado (no autorizado)
        var rCancelado = servicioQR.leerYValidarArchivo(png2, gestor);
        // 4) Lectura de QR adulterado / imagen inválida
        var rAlterado = servicioQR.validarContenidoQR("LNV|SEC-001|SEC-2026-001|SEC|PREFERENCIAL|FIRMAFALSA00", gestor);
        Path imgSinQr = Path.of("qrs", "invalido.png");
        BufferedImage blank = new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB);
        ImageIO.write(blank, "PNG", imgSinQr.toFile());
        var rIlegible = servicioQR.leerYValidarArchivo(imgSinQr, gestor);
        Files.deleteIfExists(imgSinQr);

        System.out.println("  QR generado: " + png1.toAbsolutePath());
        System.out.println("  1. Válido    -> " + rValido.estado() + " (" + rValido.detalle() + ")");
        System.out.println("  2. Duplicado -> " + rDuplicado.estado() + " (" + rDuplicado.detalle() + ")");
        System.out.println("  3. Cancelado -> " + rCancelado.estado() + " (" + rCancelado.detalle() + ")");
        System.out.println("  4. Adulterado-> " + rAlterado.estado() + " (" + rAlterado.detalle() + ")");
        System.out.println("  5. Ilegible  -> " + rIlegible.estado() + " (" + rIlegible.detalle() + ")");

        if (rValido.estado() != ServicioQR.ResultadoValidacionQR.VALIDO
                || rDuplicado.estado() != ServicioQR.ResultadoValidacionQR.DUPLICADO
                || rCancelado.estado() != ServicioQR.ResultadoValidacionQR.CANCELADO_O_NO_AUTORIZADO
                || rAlterado.estado() != ServicioQR.ResultadoValidacionQR.INVALIDO_O_ALTERADO
                || rIlegible.estado() != ServicioQR.ResultadoValidacionQR.INVALIDO_O_ALTERADO) {
            throw new AssertionError("Fallo en casos de validación QR.");
        }
    }
}
