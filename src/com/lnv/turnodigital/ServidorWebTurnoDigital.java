package com.lnv.turnodigital;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * Servidor HTTP nativo de Java 21 (com.sun.net.httpserver.HttpServer + hilos virtuales).
 * Sirve las vistas web (index.html, pantalla.html, intranet.html) y expone los endpoints
 * REST sincronizados con el núcleo concurrente Java 21, ZXing QR y MySQL (si está activo).
 */
public class ServidorWebTurnoDigital {
    private static final DateTimeFormatter LOG_FMT =
            DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter HIST_FMT =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    public static final class VentanillaInfo {
        final int id;
        final String name;
        final String areaLabel;
        final String operator;
        volatile boolean enabled = true;
        volatile String currentTicketCode = null;
        volatile Long serviceStartTime = null;
        final List<Map<String, String>> history = Collections.synchronizedList(new ArrayList<>());

        VentanillaInfo(int id, String name, String areaLabel, String operator) {
            this.id = id;
            this.name = name;
            this.areaLabel = areaLabel;
            this.operator = operator;
        }
    }

    private final ConfiguracionBD config;
    private final RepositorioMySQL repo;
    private volatile boolean mysqlConectado = false;

    private final GestorColas gestor = new GestorColas();
    private final GeneradorNumerosDeTurno generador = new GeneradorNumerosDeTurno(gestor);
    private final ServicioNotificacion notificador = new ServicioNotificacion();
    private final ServicioQR servicioQR;
    private final ConcurrentHashMap<Integer, EstadoVentanilla> estadosVentanillas = new ConcurrentHashMap<>();
    private final Map<Integer, VentanillaInfo> ventanillas = new ConcurrentHashMap<>();

    private final CopyOnWriteArrayList<Map<String, String>> auditLog = new CopyOnWriteArrayList<>();
    private final ConcurrentHashMap<String, String> notasDerivacion = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> estadoPrioridadMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Integer> ventanillaAsignadaMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> llamadoEnMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> finalizadoEnMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> qrPayloadMap = new ConcurrentHashMap<>();
    private final List<String> completedCodes = Collections.synchronizedList(new ArrayList<>());
    private final List<String> cancelledCodes = Collections.synchronizedList(new ArrayList<>());

    private final AtomicLong version = new AtomicLong(1);
    private final AtomicInteger chimeSeq = new AtomicInteger(0);
    private final AtomicInteger totalRechazados429 = new AtomicInteger(0);
    private volatile Map<String, Object> lastCalled = null;

    public ServidorWebTurnoDigital(ConfiguracionBD config) {
        this.config = config;
        this.repo = new RepositorioMySQL(config);
        this.servicioQR = new ServicioQR(Path.of(config.getCarpetaQrs()));

        ventanillas.put(1, new VentanillaInfo(1, "Ventanilla 01", "Secretaría y Bienestar · Apoyo General", "Sra. Marisol Quispe"));
        ventanillas.put(2, new VentanillaInfo(2, "Ventanilla 02", "Tesorería · Apoyo General", "Sr. Ricardo Huamán"));
        ventanillas.put(3, new VentanillaInfo(3, "Ventanilla 03", "Registros · Apoyo General", "Srta. Carla Salazar"));
        estadosVentanillas.put(1, EstadoVentanilla.DISPONIBLE);
        estadosVentanillas.put(2, EstadoVentanilla.DISPONIBLE);
        estadosVentanillas.put(3, EstadoVentanilla.DISPONIBLE);
        notificador.suscribirPantalla("TV-HallPrincipal");

        conectarMySqlOpcional();
        boolean restaurado = mysqlConectado && restaurarEstadoDesdeMySql();
        if (!restaurado) {
            cargarDatosIniciales();
        }
    }

    private void conectarMySqlOpcional() {
        if (!config.isHabilitada()) return;
        try {
            repo.inicializarEsquemaDesdeSql();
            mysqlConectado = true;
            registrarBitacora("RepositorioMySQL", "Conexión JDBC activa en MySQL (" + config.getUrl() + ").");
        } catch (Exception ex) {
            mysqlConectado = false;
            registrarBitacora("RepositorioMySQL", "MySQL no disponible en este arranque (modo memoria Java 21): " + ex.getMessage());
        }
    }

    private boolean restaurarEstadoDesdeMySql() {
        try {
            RepositorioMySQL.EstadoPersistidoBD estado = repo.cargarEstadoDesdeBD();
            if (estado.turnos().isEmpty() && estado.ultimoCorrelativo() == 0) {
                return false;
            }

            generador.restaurarEstadoDesdeBD(
                    estado.ultimoCorrelativo(),
                    estado.ultimaSecuenciaCola(),
                    estado.turnos().size(),
                    estado.emisionPausada());

            int qrsRegenerados = 0;
            RepositorioMySQL.TurnoPersistido ultimoLlamadoTurno = null;
            long maxLlamadoMs = Long.MIN_VALUE;

            for (RepositorioMySQL.TurnoPersistido p : estado.turnos()) {
                NumeroDeTurno t = new NumeroDeTurno(
                        p.correlativo(),
                        p.ordenCola(),
                        p.codigo(),
                        p.codigoCompleto(),
                        p.oficinaNombre(),
                        p.tramite(),
                        p.dni(),
                        p.prioridad(),
                        p.motivoPrioridad(),
                        p.creadoEn());
                gestor.restaurarTurnoDesdeBD(t, p.estado());

                String estPrio = (p.estadoPrioridad() != null && !p.estadoPrioridad().isBlank())
                        ? p.estadoPrioridad()
                        : (p.prioridad() == PrioridadTurno.PREFERENCIAL ? "PENDIENTE_VALIDACION" : "NO_APLICA");
                estadoPrioridadMap.put(p.codigo(), estPrio);

                if (p.notaDerivacion() != null && !p.notaDerivacion().isBlank()) {
                    notasDerivacion.put(p.codigo(), p.notaDerivacion());
                }
                if (p.ventanillaId() != null) {
                    ventanillaAsignadaMap.put(p.codigo(), p.ventanillaId());
                }
                if (p.llamadoEnMs() != null) {
                    llamadoEnMap.put(p.codigo(), p.llamadoEnMs());
                }
                if (p.finalizadoEnMs() != null) {
                    finalizadoEnMap.put(p.codigo(), p.finalizadoEnMs());
                }

                String qrPayload = (p.qrPayload() != null && !p.qrPayload().isBlank())
                        ? p.qrPayload()
                        : servicioQR.construirPayload(t);
                qrPayloadMap.put(p.codigo(), qrPayload);

                Path qrPath = Path.of(config.getCarpetaQrs(), p.codigo() + ".png");
                if (!Files.exists(qrPath)) {
                    try {
                        servicioQR.generarQR(t);
                        qrsRegenerados++;
                    } catch (Exception ignored) {}
                }

                if (p.estado() == EstadoTurno.FINALIZADO) {
                    completedCodes.add(0, p.codigo());
                    if (p.ventanillaId() != null) {
                        VentanillaInfo vi = ventanillas.get(p.ventanillaId());
                        if (vi != null) {
                            long durMs = (p.llamadoEnMs() != null && p.finalizadoEnMs() != null)
                                    ? Math.max(0, p.finalizadoEnMs() - p.llamadoEnMs()) : 0;
                            Map<String, String> h = new HashMap<>();
                            h.put("code", p.codigo());
                            h.put("officeName", p.oficinaNombre());
                            h.put("tramite", p.tramite());
                            h.put("priority", p.prioridad().name());
                            h.put("finishedAt", p.finalizadoEnMs() != null ? HIST_FMT.format(Instant.ofEpochMilli(p.finalizadoEnMs())) : "--:--:--");
                            h.put("duration", String.format("%02d:%02d", (durMs / 1000) / 60, (durMs / 1000) % 60));
                            h.put("derivedNote", p.notaDerivacion() == null ? "" : p.notaDerivacion());
                            vi.history.add(0, h);
                            if (vi.history.size() > 10) vi.history.remove(vi.history.size() - 1);
                        }
                    }
                } else if (p.estado() == EstadoTurno.CANCELADO) {
                    cancelledCodes.add(p.codigo());
                } else if (p.estado() == EstadoTurno.LLAMANDO || p.estado() == EstadoTurno.ATENDIENDO) {
                    long tsRef = p.llamadoEnMs() != null ? p.llamadoEnMs() : p.creadoEn().toEpochMilli();
                    if (tsRef >= maxLlamadoMs) {
                        maxLlamadoMs = tsRef;
                        ultimoLlamadoTurno = p;
                    }
                }
            }

            for (RepositorioMySQL.VentanillaPersistida vp : estado.ventanillas()) {
                VentanillaInfo vi = ventanillas.get(vp.id());
                if (vi == null) continue;
                vi.enabled = vp.habilitada();
                EstadoVentanilla estV = EstadoVentanilla.DISPONIBLE;
                try {
                    estV = EstadoVentanilla.valueOf(vp.estado());
                } catch (Exception ignored) {}
                if (!vi.enabled && estV == EstadoVentanilla.DISPONIBLE) {
                    estV = EstadoVentanilla.DESHABILITADA;
                }
                if (vp.turnoActualCodigo() != null && !vp.turnoActualCodigo().isBlank()) {
                    EstadoTurno estT = gestor.getEstadoTurno(vp.turnoActualCodigo());
                    if (estT == EstadoTurno.LLAMANDO || estT == EstadoTurno.ATENDIENDO) {
                        vi.currentTicketCode = vp.turnoActualCodigo();
                        estV = estT == EstadoTurno.LLAMANDO ? EstadoVentanilla.LLAMANDO : EstadoVentanilla.ATENDIENDO;
                        vi.serviceStartTime = llamadoEnMap.getOrDefault(vp.turnoActualCodigo(), System.currentTimeMillis());
                    } else {
                        vi.currentTicketCode = null;
                        vi.serviceStartTime = null;
                        estV = vi.enabled ? EstadoVentanilla.DISPONIBLE : EstadoVentanilla.DESHABILITADA;
                    }
                }
                estadosVentanillas.put(vp.id(), estV);
            }

            if (ultimoLlamadoTurno != null && ultimoLlamadoTurno.ventanillaId() != null) {
                NumeroDeTurno tLc = gestor.getTurno(ultimoLlamadoTurno.codigo());
                VentanillaInfo vLc = ventanillas.get(ultimoLlamadoTurno.ventanillaId());
                if (tLc != null && vLc != null) {
                    actualizarLastCalled(tLc, vLc, false);
                    if (ultimoLlamadoTurno.llamadoEnMs() != null) {
                        lastCalled.put("calledAt", ultimoLlamadoTurno.llamadoEnMs());
                    }
                }
            }

            if (!estado.bitacora().isEmpty()) {
                auditLog.clear();
                for (RepositorioMySQL.BitacoraPersistida b : estado.bitacora()) {
                    auditLog.add(Map.of(
                            "time", b.hora(),
                            "component", b.componente(),
                            "detail", b.detalle()
                    ));
                }
            }

            chimeSeq.set(0);
            registrarBitacora("RepositorioMySQL",
                    "Recuperados " + estado.turnos().size() + " turno(s) desde MySQL (correlativo="
                            + estado.ultimoCorrelativo() + ", QRs regenerados=" + qrsRegenerados + ").");
            return true;
        } catch (Exception ex) {
            registrarBitacora("RepositorioMySQL", "No se pudo restaurar estado desde MySQL: " + ex.getMessage());
            return false;
        }
    }

    private void cargarDatosIniciales() {
        var t1 = emitirInterno("Secretaría Académica", "Constancia de estudios", "72941058", PrioridadTurno.REGULAR, "", "Inicialización");
        if (t1.ok()) {
            llamarSiguienteInterno(1);
            iniciarAtencionInterno(1);
        }
        emitirInterno("Tesorería", "Pago de matrícula", "74819203", PrioridadTurno.REGULAR, "", "Inicialización");
        emitirInterno("Registros Académicos", "Convalidación de cursos", "71583920", PrioridadTurno.REGULAR, "", "Inicialización");
        emitirInterno("Bienestar Estudiantil", "Beca socioeconómica", "40918273", PrioridadTurno.PREFERENCIAL, "Adulto mayor (60+ años)", "Inicialización");
        chimeSeq.set(0);
    }

    public void iniciar(int puerto) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(puerto), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());

        server.createContext("/api/estado", this::handleEstado);
        server.createContext("/api/turnos/cancelar", this::handleCancelarCola);
        server.createContext("/api/turnos", this::handleTurnos);
        server.createContext("/api/ventanillas/llamar", this::handleLlamar);
        server.createContext("/api/ventanillas/rellamar", this::handleRellamar);
        server.createContext("/api/ventanillas/iniciar", this::handleIniciar);
        server.createContext("/api/ventanillas/finalizar", this::handleFinalizar);
        server.createContext("/api/ventanillas/cancelar", this::handleCancelarVentanilla);
        server.createContext("/api/ventanillas/reclasificar", this::handleReclasificar);
        server.createContext("/api/ventanillas/derivar", this::handleDerivar);
        server.createContext("/api/ventanillas/pausar", this::handlePausar);
        server.createContext("/api/ventanillas/habilitar", this::handleHabilitar);
        server.createContext("/api/supervisor/emision", this::handleToggleEmision);
        server.createContext("/api/supervisor/rafaga", this::handleRafaga);
        server.createContext("/api/supervisor/carrera", this::handleCarrera);
        server.createContext("/api/supervisor/reiniciar", this::handleReiniciar);
        server.createContext("/api/supervisor/limpiar-bitacora", this::handleLimpiarBitacora);
        server.createContext("/api/qr/validar-imagen", this::handleValidarQrImagen);
        server.createContext("/api/qr/validar", this::handleValidarQr);
        server.createContext("/", this::handleStatic);

        server.start();
        System.out.println("====================================================================");
        System.out.println(" LNV TurnoDigital · Servidor Java 21 (Hilos Virtuales + ZXing QR)");
        System.out.println("====================================================================");
        System.out.println("  Estado MySQL      : " + (mysqlConectado ? "CONECTADO (transacciones JDBC activas)" : "Modo memoria (inicia MySQL en XAMPP para persistencia JDBC)"));
        System.out.println("  Portal Estudiante : http://localhost:" + puerto + "/index.html");
        System.out.println("  Pantalla Pública  : http://localhost:" + puerto + "/pantalla.html");
        System.out.println("  Intranet Privada  : http://localhost:" + puerto + "/intranet.html");
        System.out.println("====================================================================");
    }

    // =========================================================================
    // LÓGICA CONCURRENTE SINCRONIZADA CON JAVA 21 + ZXING + MYSQL
    // =========================================================================
    private GeneradorNumerosDeTurno.ResultadoEmision emitirInterno(
            String oficina, String tramite, String dni, PrioridadTurno prio, String motivo, String origen) {
        try {
            generador.validarSolicitudAsync(oficina, tramite, dni).get(2, TimeUnit.SECONDS);
        } catch (Exception ignored) {}

        var res = generador.emitirNumeroDeTurno(oficina, tramite, dni, prio, motivo);
        if (!res.ok()) {
            registrarBitacora("GestorColas", "HTTP " + res.statusHttp() + " (" + origen + "): " + res.mensaje());
            version.incrementAndGet();
            return res;
        }

        NumeroDeTurno t = res.turno();
        estadoPrioridadMap.put(t.getCodigo(), prio == PrioridadTurno.PREFERENCIAL ? "PENDIENTE_VALIDACION" : "NO_APLICA");
        String payload = servicioQR.construirPayload(t);
        qrPayloadMap.put(t.getCodigo(), payload);
        try {
            servicioQR.generarQR(t);
        } catch (Exception ignored) {}

        if (mysqlConectado) {
            try {
                repo.registrarEmisionTransaccional(t, payload);
            } catch (Exception ex) {
                registrarBitacora("RepositorioMySQL", "Aviso BD al emitir " + t.getCodigo() + ": " + ex.getMessage());
            }
        }

        registrarBitacora("GeneradorTickets",
                "HTTP 201 · Emitido " + t.getCodigoCompleto() + " [" + t.getPrioridad() + "] (" + origen + ") + QR PNG.");
        version.incrementAndGet();
        return res;
    }

    private synchronized NumeroDeTurno llamarSiguienteInterno(int idV) {
        VentanillaInfo info = ventanillas.get(idV);
        EstadoVentanilla est = estadosVentanillas.get(idV);
        if (info == null || !info.enabled || est == EstadoVentanilla.DESHABILITADA || est == EstadoVentanilla.PAUSA || info.currentTicketCode != null) {
            return null;
        }

        try {
            var areasPrimarias = GestorColas.areasPrimariasPorVentanilla(idV);
            NumeroDeTurno t = gestor.obtenerSiguienteTurno(10, areasPrimarias);
            if (t == null) return null;

            String codOfi = GestorColas.mapearCodigoOficina(t.getOficina());
            String modoRuta = areasPrimarias.contains(codOfi) ? "Afinidad de área" : "Apoyo polivalente";

            long now = System.currentTimeMillis();
            info.currentTicketCode = t.getCodigo();
            info.serviceStartTime = now;
            estadosVentanillas.put(idV, EstadoVentanilla.LLAMANDO);
            ventanillaAsignadaMap.put(t.getCodigo(), idV);
            llamadoEnMap.put(t.getCodigo(), now);
            notificador.difundirLlamado(idV, t, false);

            actualizarLastCalled(t, info, false);
            chimeSeq.incrementAndGet();
            version.incrementAndGet();

            if (mysqlConectado) {
                try {
                    repo.actualizarEstadoTurnoTransaccional(t.getCodigo(), EstadoTurno.LLAMANDO, idV, null, null, null);
                } catch (Exception ignored) {}
            }

            registrarBitacora("VentanillaWorker", info.name + " ejecutó take() -> " + t.getCodigo() + " [" + t.getPrioridad() + "] · " + modoRuta + ".");
            return t;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private synchronized boolean iniciarAtencionInterno(int idV) {
        VentanillaInfo info = ventanillas.get(idV);
        if (info == null || info.currentTicketCode == null || estadosVentanillas.get(idV) != EstadoVentanilla.LLAMANDO) {
            return false;
        }
        String cod = info.currentTicketCode;
        if (!gestor.iniciarAtencion(cod)) return false;

        estadosVentanillas.put(idV, EstadoVentanilla.ATENDIENDO);
        info.serviceStartTime = System.currentTimeMillis();
        NumeroDeTurno t = gestor.getTurno(cod);
        String estPrio = null;
        if (t != null && t.getPrioridad() == PrioridadTurno.PREFERENCIAL) {
            estPrio = "VALIDADO";
            estadoPrioridadMap.put(cod, estPrio);
            registrarBitacora("VentanillaWorker", info.name + " VALIDÓ atención preferencial para " + cod + " -> ATENDIENDO.");
        } else {
            registrarBitacora("VentanillaWorker", info.name + " inició atención de " + cod + ".");
        }

        if (mysqlConectado) {
            try {
                repo.actualizarEstadoTurnoTransaccional(cod, EstadoTurno.ATENDIENDO, idV, null, estPrio, null);
            } catch (Exception ignored) {}
        }
        version.incrementAndGet();
        return true;
    }

    private synchronized String finalizarAtencionInterno(int idV, String notaDerivacion) {
        VentanillaInfo info = ventanillas.get(idV);
        if (info == null || info.currentTicketCode == null || estadosVentanillas.get(idV) != EstadoVentanilla.ATENDIENDO) {
            return null;
        }
        String cod = info.currentTicketCode;
        if (!gestor.finalizarAtencion(cod)) return null;

        long now = System.currentTimeMillis();
        long durMs = info.serviceStartTime != null ? Math.max(0, now - info.serviceStartTime) : 0;
        finalizadoEnMap.put(cod, now);
        if (notaDerivacion != null && !notaDerivacion.isBlank()) {
            notasDerivacion.put(cod, notaDerivacion);
        }
        completedCodes.add(0, cod);

        NumeroDeTurno t = gestor.getTurno(cod);
        Map<String, String> h = new HashMap<>();
        h.put("code", cod);
        h.put("officeName", t != null ? t.getOficina() : "");
        h.put("tramite", t != null ? t.getTramite() : "");
        h.put("priority", t != null ? t.getPrioridad().name() : "REGULAR");
        h.put("finishedAt", HIST_FMT.format(Instant.ofEpochMilli(now)));
        h.put("duration", String.format("%02d:%02d", (durMs / 1000) / 60, (durMs / 1000) % 60));
        h.put("derivedNote", notaDerivacion == null ? "" : notaDerivacion);
        info.history.add(0, h);
        if (info.history.size() > 10) info.history.remove(info.history.size() - 1);

        info.currentTicketCode = null;
        info.serviceStartTime = null;
        estadosVentanillas.put(idV, info.enabled ? EstadoVentanilla.DISPONIBLE : EstadoVentanilla.DESHABILITADA);

        if (mysqlConectado) {
            try {
                repo.actualizarEstadoTurnoTransaccional(cod, EstadoTurno.FINALIZADO, idV, null, null, notaDerivacion);
            } catch (Exception ignored) {}
        }

        registrarBitacora("VentanillaWorker", info.name + " finalizó " + cod + " -> DISPONIBLE.");
        version.incrementAndGet();
        return cod;
    }

    private void actualizarLastCalled(NumeroDeTurno t, VentanillaInfo info, boolean isRecall) {
        Map<String, Object> lc = new HashMap<>();
        lc.put("ticketCode", t.getCodigo());
        lc.put("fullCode", t.getCodigoCompleto());
        lc.put("officeName", t.getOficina());
        lc.put("tramite", t.getTramite());
        lc.put("priority", t.getPrioridad().name());
        lc.put("priorityReason", t.getMotivoPrioridad());
        lc.put("windowId", info.id);
        lc.put("windowName", info.name);
        lc.put("calledAt", System.currentTimeMillis());
        lc.put("isRecall", isRecall);
        this.lastCalled = lc;
    }

    // =========================================================================
    // HANDLERS HTTP
    // =========================================================================
    private String obtenerOCrearDeviceId(HttpExchange ex) {
        List<String> cookieHeaders = ex.getRequestHeaders().get("Cookie");
        if (cookieHeaders != null) {
            for (String header : cookieHeaders) {
                if (header == null) continue;
                for (String parte : header.split(";")) {
                    String limpio = parte.trim();
                    if (limpio.startsWith("LNV_DEVICE_ID=")) {
                        String valor = limpio.substring("LNV_DEVICE_ID=".length()).trim();
                        if (valor.matches("[A-Za-z0-9-]{8,64}")) {
                            return valor;
                        }
                    }
                }
            }
        }
        String nuevoId = UUID.randomUUID().toString();
        String proto = ex.getRequestHeaders().getFirst("X-Forwarded-Proto");
        boolean esHttps = proto != null && proto.toLowerCase().contains("https");
        String setCookie = "LNV_DEVICE_ID=" + nuevoId + "; Path=/; Max-Age=86400; HttpOnly; SameSite=Lax"
                + (esHttps ? "; Secure" : "");
        ex.getResponseHeaders().add("Set-Cookie", setCookie);
        return nuevoId;
    }

    private void handleEstado(HttpExchange ex) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"ok\":false}");
            return;
        }
        String deviceId = obtenerOCrearDeviceId(ex);
        String devActiveCode = gestor.getCodigoActivoPorDispositivo(deviceId);
        sendJson(ex, 200, construirEstadoJson(devActiveCode));
    }

    private void handleTurnos(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"ok\":false}");
            return;
        }
        String deviceId = obtenerOCrearDeviceId(ex);
        String turnoDispositivo = gestor.reservarDispositivoActivo(deviceId);
        if (turnoDispositivo != null) {
            totalRechazados429.incrementAndGet();
            if ("RESERVADO".equals(turnoDispositivo)) {
                registrarBitacora("GestorColas", "HTTP 429 Too Many Requests: solicitud concurrente simultánea bloqueada para el mismo dispositivo.");
                version.incrementAndGet();
                sendJson(ex, 429, "{\"ok\":false,\"status\":429,\"reason\":\"Ya hay una solicitud en proceso desde este dispositivo. Intenta en un momento.\",\"existingCode\":null}");
            } else {
                registrarBitacora("GestorColas", "HTTP 429 Too Many Requests: dispositivo bloqueado atómicamente (turno activo " + turnoDispositivo + ").");
                version.incrementAndGet();
                sendJson(ex, 429, String.format(
                        "{\"ok\":false,\"status\":429,\"reason\":\"Este dispositivo ya tiene el turno activo %s. Espera a que finalice o cancélalo antes de pedir otro (incluso con otro DNI).\",\"existingCode\":\"%s\"}",
                        esc(turnoDispositivo), esc(turnoDispositivo)));
            }
            return;
        }

        boolean confirmado = false;
        try {
            Map<String, String> p = parseBody(readBody(ex));
            String oficina = p.getOrDefault("officeId", p.getOrDefault("oficina", "Secretaría Académica"));
            String nombreOficina = mapearNombreOficina(oficina);
            String tramite = p.getOrDefault("tramite", "Constancia de estudios");
            String dni = p.getOrDefault("dni", "");
            PrioridadTurno prio = "PREFERENCIAL".equalsIgnoreCase(p.getOrDefault("priority", p.get("prioridad")))
                    ? PrioridadTurno.PREFERENCIAL : PrioridadTurno.REGULAR;
            String motivo = p.getOrDefault("priorityReason", p.getOrDefault("motivo", ""));
            String source = p.getOrDefault("source", "PortalEstudiante");

            var res = emitirInterno(nombreOficina, tramite, dni, prio, motivo, source);
            if (!res.ok()) {
                String exJson = res.codigoExistente() != null ? "\"" + esc(res.codigoExistente()) + "\"" : "null";
                sendJson(ex, res.statusHttp(), String.format(
                        "{\"ok\":false,\"status\":%d,\"reason\":\"%s\",\"existingCode\":%s}",
                        res.statusHttp(), esc(res.mensaje()), exJson));
                return;
            }
            NumeroDeTurno t = res.turno();
            gestor.confirmarDispositivoActivo(deviceId, t.getCodigo());
            confirmado = true;
            int pos = gestor.getSnapshotColaOrdenada().indexOf(t) + 1;
            sendJson(ex, 201, String.format(
                    "{\"ok\":true,\"status\":201,\"position\":%d,\"ticket\":%s}",
                    Math.max(1, pos), serializarTicket(t)));
        } finally {
            if (!confirmado) {
                gestor.liberarDispositivoPorReserva(deviceId, "RESERVADO");
            }
        }
    }

    private void handleCancelarCola(HttpExchange ex) throws IOException {
        Map<String, String> p = parseBody(readBody(ex));
        String code = p.getOrDefault("code", "").trim().toUpperCase();
        String actor = p.getOrDefault("actor", "Estudiante");
        if (!gestor.cancelarTurnoEnCola(code)) {
            sendJson(ex, 409, "{\"ok\":false,\"reason\":\"El turno ya fue llamado o finalizado.\"}");
            return;
        }
        finalizadoEnMap.put(code, System.currentTimeMillis());
        cancelledCodes.add(code);
        if (mysqlConectado) {
            try {
                repo.actualizarEstadoTurnoTransaccional(code, EstadoTurno.CANCELADO, null, null, null, "Cancelado por " + actor);
            } catch (Exception ignored) {}
        }
        registrarBitacora("GestorColas", "replace(" + code + ", EN_COLA, CANCELADO) EXITOSO (" + actor + ").");
        version.incrementAndGet();
        sendJson(ex, 200, "{\"ok\":true}");
    }

    private void handleLlamar(HttpExchange ex) throws IOException {
        Map<String, String> p = parseBody(readBody(ex));
        int idV = Integer.parseInt(p.getOrDefault("windowId", "1"));
        NumeroDeTurno t = llamarSiguienteInterno(idV);
        if (t == null) {
            sendJson(ex, 200, "{\"ok\":false,\"reason\":\"No se pudo llamar siguiente turno.\"}");
            return;
        }
        sendJson(ex, 200, "{\"ok\":true,\"code\":\"" + esc(t.getCodigo()) + "\"}");
    }

    private synchronized void handleRellamar(HttpExchange ex) throws IOException {
        Map<String, String> p = parseBody(readBody(ex));
        int idV = Integer.parseInt(p.getOrDefault("windowId", "1"));
        VentanillaInfo info = ventanillas.get(idV);
        if (info == null || info.currentTicketCode == null || estadosVentanillas.get(idV) != EstadoVentanilla.LLAMANDO) {
            sendJson(ex, 409, "{\"ok\":false}");
            return;
        }
        NumeroDeTurno t = gestor.getTurno(info.currentTicketCode);
        if (t != null) {
            notificador.difundirLlamado(idV, t, true);
            actualizarLastCalled(t, info, true);
            chimeSeq.incrementAndGet();
            version.incrementAndGet();
            registrarBitacora("ServicioNotificacion", "Re-llamado -> " + t.getCodigo() + " en " + info.name);
        }
        sendJson(ex, 200, "{\"ok\":true}");
    }

    private void handleIniciar(HttpExchange ex) throws IOException {
        Map<String, String> p = parseBody(readBody(ex));
        int idV = Integer.parseInt(p.getOrDefault("windowId", "1"));
        boolean ok = iniciarAtencionInterno(idV);
        sendJson(ex, ok ? 200 : 409, "{\"ok\":" + ok + "}");
    }

    private void handleFinalizar(HttpExchange ex) throws IOException {
        Map<String, String> p = parseBody(readBody(ex));
        int idV = Integer.parseInt(p.getOrDefault("windowId", "1"));
        String cod = finalizarAtencionInterno(idV, p.getOrDefault("derivedNote", ""));
        sendJson(ex, cod != null ? 200 : 409, "{\"ok\":" + (cod != null) + "}");
    }

    private synchronized void handleCancelarVentanilla(HttpExchange ex) throws IOException {
        Map<String, String> p = parseBody(readBody(ex));
        int idV = Integer.parseInt(p.getOrDefault("windowId", "1"));
        String motivo = p.getOrDefault("reason", "Cancelado en ventanilla");
        VentanillaInfo info = ventanillas.get(idV);
        if (info == null || info.currentTicketCode == null) {
            sendJson(ex, 409, "{\"ok\":false,\"reason\":\"No hay turno activo en esta ventanilla.\"}");
            return;
        }
        String cod = info.currentTicketCode;
        if (!gestor.cancelarTurnoEnVentanilla(cod)) {
            sendJson(ex, 409, "{\"ok\":false,\"reason\":\"Estado no cancelable.\"}");
            return;
        }
        finalizadoEnMap.put(cod, System.currentTimeMillis());
        notasDerivacion.put(cod, motivo);
        cancelledCodes.add(cod);
        if (lastCalled != null && cod.equals(lastCalled.get("ticketCode"))) {
            lastCalled = null;
        }
        info.currentTicketCode = null;
        info.serviceStartTime = null;
        estadosVentanillas.put(idV, info.enabled ? EstadoVentanilla.DISPONIBLE : EstadoVentanilla.DESHABILITADA);

        if (mysqlConectado) {
            try {
                repo.actualizarEstadoTurnoTransaccional(cod, EstadoTurno.CANCELADO, idV, null, null, motivo);
            } catch (Exception ignored) {}
        }
        registrarBitacora("VentanillaWorker", info.name + " canceló " + cod + " (" + motivo + ").");
        version.incrementAndGet();
        sendJson(ex, 200, "{\"ok\":true,\"code\":\"" + esc(cod) + "\"}");
    }

    private synchronized void handleReclasificar(HttpExchange ex) throws IOException {
        Map<String, String> p = parseBody(readBody(ex));
        int idV = Integer.parseInt(p.getOrDefault("windowId", "1"));
        String motivo = p.getOrDefault("reason", "No acredita condición preferencial");
        VentanillaInfo info = ventanillas.get(idV);
        if (info == null || info.currentTicketCode == null) {
            sendJson(ex, 409, "{\"ok\":false,\"reason\":\"No hay turno activo.\"}");
            return;
        }
        String cod = info.currentTicketCode;
        if (!gestor.reclasificarARegular(cod, generador.getSecuenciaCola())) {
            sendJson(ex, 409, "{\"ok\":false,\"reason\":\"Solo se pueden reclasificar turnos preferenciales.\"}");
            return;
        }
        estadoPrioridadMap.put(cod, "RECLASIFICADO_A_REGULAR");
        ventanillaAsignadaMap.remove(cod);
        llamadoEnMap.remove(cod);

        NumeroDeTurno tActualizado = gestor.getTurno(cod);
        if (tActualizado != null) {
            String payload = servicioQR.construirPayload(tActualizado);
            qrPayloadMap.put(cod, payload);
            try { servicioQR.generarQR(tActualizado); } catch (Exception ignored) {}
        }
        if (lastCalled != null && cod.equals(lastCalled.get("ticketCode"))) {
            lastCalled = null;
        }
        info.currentTicketCode = null;
        info.serviceStartTime = null;
        estadosVentanillas.put(idV, info.enabled ? EstadoVentanilla.DISPONIBLE : EstadoVentanilla.DESHABILITADA);

        if (mysqlConectado) {
            try {
                repo.actualizarEstadoTurnoTransaccional(cod, EstadoTurno.EN_COLA, idV, PrioridadTurno.REGULAR, "RECLASIFICADO_A_REGULAR", motivo);
            } catch (Exception ignored) {}
        }
        int pos = gestor.getSnapshotColaOrdenada().indexOf(tActualizado) + 1;
        registrarBitacora("GestorColas", info.name + " reclasificó " + cod + " a REGULAR -> puesto #" + pos);
        version.incrementAndGet();
        sendJson(ex, 200, "{\"ok\":true,\"position\":" + Math.max(1, pos) + "}");
    }

    private synchronized void handleDerivar(HttpExchange ex) throws IOException {
        Map<String, String> p = parseBody(readBody(ex));
        int idV = Integer.parseInt(p.getOrDefault("windowId", "1"));
        String targetOffice = p.getOrDefault("targetOfficeId", "TES");
        String targetTramite = p.getOrDefault("targetTramite", "Derecho de trámite");
        VentanillaInfo info = ventanillas.get(idV);
        if (info == null || info.currentTicketCode == null) {
            sendJson(ex, 409, "{\"ok\":false,\"reason\":\"Sin turno activo\"}");
            return;
        }
        NumeroDeTurno actual = gestor.getTurno(info.currentTicketCode);
        String originalCode = info.currentTicketCode;
        String fin = finalizarAtencionInterno(idV, "Derivado a " + targetOffice);
        if (fin == null) {
            sendJson(ex, 409, "{\"ok\":false,\"reason\":\"Debe iniciar atención antes de derivar\"}");
            return;
        }
        var res = emitirInterno(
                mapearNombreOficina(targetOffice),
                targetTramite,
                actual != null ? actual.getDni() : "",
                actual != null ? actual.getPrioridad() : PrioridadTurno.REGULAR,
                actual != null ? actual.getMotivoPrioridad() : "",
                "Derivación-" + info.name);
        if (!res.ok()) {
            sendJson(ex, res.statusHttp(), "{\"ok\":false,\"reason\":\"" + esc(res.mensaje()) + "\"}");
            return;
        }
        sendJson(ex, 200, String.format("{\"ok\":true,\"originalCode\":\"%s\",\"ticket\":%s}",
                esc(originalCode), serializarTicket(res.turno())));
    }

    private synchronized void handlePausar(HttpExchange ex) throws IOException {
        Map<String, String> p = parseBody(readBody(ex));
        int idV = Integer.parseInt(p.getOrDefault("windowId", "1"));
        VentanillaInfo info = ventanillas.get(idV);
        if (info == null || !info.enabled || info.currentTicketCode != null) {
            sendJson(ex, 409, "{\"ok\":false}");
            return;
        }
        EstadoVentanilla next = estadosVentanillas.get(idV) == EstadoVentanilla.PAUSA
                ? EstadoVentanilla.DISPONIBLE : EstadoVentanilla.PAUSA;
        estadosVentanillas.put(idV, next);
        if (mysqlConectado) {
            try { repo.actualizarEstadoVentanilla(idV, info.enabled, next.name(), info.currentTicketCode); } catch (Exception ignored) {}
        }
        registrarBitacora("VentanillaWorker", info.name + " cambió estado a " + next);
        version.incrementAndGet();
        sendJson(ex, 200, "{\"ok\":true,\"status\":\"" + next + "\"}");
    }

    private synchronized void handleHabilitar(HttpExchange ex) throws IOException {
        Map<String, String> p = parseBody(readBody(ex));
        int idV = Integer.parseInt(p.getOrDefault("windowId", "1"));
        VentanillaInfo info = ventanillas.get(idV);
        if (info == null || info.currentTicketCode != null) {
            sendJson(ex, 409, "{\"ok\":false}");
            return;
        }
        info.enabled = !info.enabled;
        EstadoVentanilla next = info.enabled ? EstadoVentanilla.DISPONIBLE : EstadoVentanilla.DESHABILITADA;
        estadosVentanillas.put(idV, next);
        if (mysqlConectado) {
            try { repo.actualizarEstadoVentanilla(idV, info.enabled, next.name(), null); } catch (Exception ignored) {}
        }
        registrarBitacora("Supervisor", info.name + (info.enabled ? " HABILITADA" : " DESHABILITADA"));
        version.incrementAndGet();
        sendJson(ex, 200, "{\"ok\":true,\"enabled\":" + info.enabled + "}");
    }

    private void handleToggleEmision(HttpExchange ex) throws IOException {
        boolean pausada = !generador.isEmisionPausada();
        generador.setEmisionPausada(pausada);
        if (mysqlConectado) {
            try { repo.actualizarEmisionPausada(pausada); } catch (Exception ignored) {}
        }
        registrarBitacora("Supervisor", pausada ? "Emisión global PAUSADA (HTTP 503)." : "Emisión global REANUDADA.");
        version.incrementAndGet();
        sendJson(ex, 200, "{\"ok\":true,\"emisionPausada\":" + pausada + "}");
    }

    private void handleRafaga(HttpExchange ex) throws IOException {
        Map<String, String> p = parseBody(readBody(ex));
        int count = Math.min(120, Math.max(1, Integer.parseInt(p.getOrDefault("count", "20"))));
        int beforeCorr = generador.getCorrelativoActual();
        long t0 = System.nanoTime();

        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch latch = new CountDownLatch(1);
        List<Future<GeneradorNumerosDeTurno.ResultadoEmision>> futs = new ArrayList<>();
        String[] oficinas = {"Secretaría Académica", "Tesorería", "Registros Académicos", "Bienestar Estudiantil"};

        for (int i = 0; i < count; i++) {
            final int idx = i;
            futs.add(pool.submit(() -> {
                latch.await();
                PrioridadTurno prio = (idx % 5 == 0) ? PrioridadTurno.PREFERENCIAL : PrioridadTurno.REGULAR;
                String dni = "79" + String.format("%06d", (beforeCorr + idx + 1) % 999999);
                return emitirInterno(oficinas[idx % 4], "Trámite ráfaga #" + (idx + 1), dni, prio,
                        prio == PrioridadTurno.PREFERENCIAL ? "Adulto mayor (60+ años)" : "", "PoolProductor");
            }));
        }
        latch.countDown();
        int admitted = 0, rejected = 0, prefAdmitted = 0;
        for (var f : futs) {
            try {
                var r = f.get(15, TimeUnit.SECONDS);
                if (r.ok()) {
                    admitted++;
                    if (r.turno().getPrioridad() == PrioridadTurno.PREFERENCIAL) prefAdmitted++;
                } else {
                    rejected++;
                }
            } catch (Exception ignored) { rejected++; }
        }
        pool.shutdown();
        long elapsedMs = Math.max(1, Math.round((System.nanoTime() - t0) / 1_000_000.0));
        boolean noGaps = generador.getCorrelativoActual() == beforeCorr + admitted;
        version.incrementAndGet();

        sendJson(ex, 200, String.format(
                "{\"ok\":true,\"count\":%d,\"admitted\":%d,\"rejected\":%d,\"preferentialAdmitted\":%d,\"elapsed\":%d,\"noGaps\":%s,\"queueLength\":%d,\"correlativo\":%d}",
                count, admitted, rejected, prefAdmitted, elapsedMs, noGaps, gestor.getEnEspera(), generador.getCorrelativoActual()));
    }

    private void handleCarrera(HttpExchange ex) throws IOException {
        List<NumeroDeTurno> cola = gestor.getSnapshotColaOrdenada();
        if (cola.isEmpty()) {
            var em = emitirInterno("Secretaría Académica", "Constancia de estudios", "70012345", PrioridadTurno.REGULAR, "", "TestCarrera-Setup");
            if (!em.ok()) {
                sendJson(ex, 409, "{\"ok\":false,\"reason\":\"" + esc(em.mensaje()) + "\"}");
                return;
            }
            cola = gestor.getSnapshotColaOrdenada();
        }
        String targetCode = cola.get(0).getCodigo();
        boolean cancelWins = gestor.cancelarTurnoEnCola(targetCode);
        if (cancelWins) {
            finalizadoEnMap.put(targetCode, System.currentTimeMillis());
            cancelledCodes.add(targetCode);
            if (mysqlConectado) {
                try {
                    repo.actualizarEstadoTurnoTransaccional(targetCode, EstadoTurno.CANCELADO, null, null, null, "Cancelado en carrera CAS");
                } catch (Exception ignored) {}
            }
            registrarBitacora("VentanillaWorker", "Carrera CAS sobre " + targetCode + ": ganó CANCELAR; ventanillas omitieron.");
            version.incrementAndGet();
            sendJson(ex, 200, "{\"ok\":true,\"winner\":\"cancel\",\"targetCode\":\"" + esc(targetCode) + "\",\"winALabel\":\"Ventanilla 02\",\"winBLabel\":\"Ventanilla 03\"}");
        } else {
            sendJson(ex, 200, "{\"ok\":true,\"winner\":\"window\",\"targetCode\":\"" + esc(targetCode) + "\",\"winALabel\":\"Ventanilla 01\",\"winBLabel\":\"Ventanilla 02\"}");
        }
    }

    private synchronized void handleReiniciar(HttpExchange ex) throws IOException {
        boolean emisionPausada = generador.isEmisionPausada();
        int enEspera = gestor.getEnEspera();
        int enAtencion = gestor.getTotalEnAtencion();
        if (!generador.reiniciarCorrelativoDiario()) {
            registrarBitacora("GeneradorTickets", "ReentrantLock BLOQUEÓ reinicio (emision_pausada=" + emisionPausada + ", en_cola=" + enEspera + ", en_atencion=" + enAtencion + ").");
            version.incrementAndGet();
            sendJson(ex, 409, "{\"ok\":false,\"emisionPausada\":" + emisionPausada + ",\"enEspera\":" + enEspera + ",\"enAtencion\":" + enAtencion + "}");
            return;
        }
        completedCodes.clear();
        cancelledCodes.clear();
        notasDerivacion.clear();
        estadoPrioridadMap.clear();
        ventanillaAsignadaMap.clear();
        llamadoEnMap.clear();
        finalizadoEnMap.clear();
        qrPayloadMap.clear();
        totalRechazados429.set(0);
        lastCalled = null;
        ventanillas.values().forEach(v -> v.history.clear());
        if (mysqlConectado) {
            try { repo.limpiarDatosPrueba(); } catch (Exception ignored) {}
        }
        registrarBitacora("GeneradorTickets", "ReentrantLock: correlativo reiniciado a 000.");
        version.incrementAndGet();
        sendJson(ex, 200, "{\"ok\":true}");
    }

    private void handleLimpiarBitacora(HttpExchange ex) throws IOException {
        auditLog.clear();
        registrarBitacora("Supervisor", "Vista de bitácora limpiada por el operador.");
        version.incrementAndGet();
        sendJson(ex, 200, "{\"ok\":true}");
    }

    private void handleValidarQr(HttpExchange ex) throws IOException {
        Map<String, String> p = parseBody(readBody(ex));
        String rawCodigo = p.getOrDefault("codigo", "").trim();
        String payload = p.getOrDefault("payload", "").trim();
        if (payload.isEmpty() && rawCodigo.contains("|")) {
            payload = rawCodigo;
        }

        ServicioQR.RespuestaQR resp;
        if (!payload.isEmpty()) {
            resp = servicioQR.validarContenidoQR(payload, gestor);
        } else {
            String safeCodigo = rawCodigo.toUpperCase().replaceAll("[^A-Z0-9-]", "");
            if (safeCodigo.isEmpty()) {
                resp = new ServicioQR.RespuestaQR(ServicioQR.ResultadoValidacionQR.INVALIDO_O_ALTERADO, null, rawCodigo, "Código QR vacío o con caracteres inválidos.");
            } else {
                resp = servicioQR.leerYValidarArchivo(Path.of(config.getCarpetaQrs(), safeCodigo + ".png"), gestor);
            }
        }

        finalizarValidacionQr(ex, resp);
    }

    private void handleValidarQrImagen(HttpExchange ex) throws IOException {
        String query = ex.getRequestURI().getRawQuery();
        boolean esEscaneoVivo = query != null && query.contains("scan=1");

        byte[] bytes;
        try (InputStream is = ex.getRequestBody()) {
            bytes = is.readNBytes(5 * 1024 * 1024);
        }
        if (bytes.length == 0) {
            sendJson(ex, 400, "{\"ok\":false,\"estado\":\"INVALIDO_O_ALTERADO\",\"detalle\":\"Imagen vacía.\"}");
            return;
        }

        BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
        if (img == null) {
            sendJson(ex, 400, "{\"ok\":false,\"estado\":\"INVALIDO_O_ALTERADO\",\"detalle\":\"Formato de imagen no soportado.\"}");
            return;
        }

        ServicioQR.RespuestaQR resp = servicioQR.leerYValidarImagen(img, gestor);
        if (esEscaneoVivo && resp.codigoTurno() == null && (resp.contenidoLeido() == null || resp.contenidoLeido().isEmpty())) {
            sendJson(ex, 200, "{\"ok\":true,\"sinQr\":true,\"estado\":\"SIN_QR\"}");
            return;
        }
        finalizarValidacionQr(ex, resp);
    }

    private void finalizarValidacionQr(HttpExchange ex, ServicioQR.RespuestaQR resp) throws IOException {
        if (mysqlConectado) {
            try {
                repo.registrarValidacionQR(resp.codigoTurno(), resp.estado(), resp.detalle());
            } catch (Exception ignored) {}
        }
        registrarBitacora("ServicioQR", "Validación ZXing (" + (resp.codigoTurno() != null ? resp.codigoTurno() : "?") + "): " + resp.estado());
        version.incrementAndGet();

        sendJson(ex, 200, String.format(
                "{\"ok\":true,\"estado\":\"%s\",\"codigoTurno\":\"%s\",\"detalle\":\"%s\"}",
                resp.estado(), esc(resp.codigoTurno()), esc(resp.detalle())));
    }

    // =========================================================================
    // SERIALIZACIÓN JSON DEL ESTADO COMPLETO Y ARCHIVOS ESTÁTICOS
    // =========================================================================
    private String construirEstadoJson(String deviceActiveCode) {
        List<NumeroDeTurno> cola = gestor.getSnapshotColaOrdenada();
        String queueCodesJson = cola.stream().map(t -> "\"" + esc(t.getCodigo()) + "\"").collect(Collectors.joining(","));

        // Reconstruir mapa completo de tickets conocidos
        List<String> todosCodigos = new ArrayList<>();
        cola.forEach(t -> todosCodigos.add(t.getCodigo()));
        ventanillas.values().forEach(v -> {
            if (v.currentTicketCode != null && !todosCodigos.contains(v.currentTicketCode)) todosCodigos.add(v.currentTicketCode);
        });
        synchronized (completedCodes) {
            for (String c : completedCodes) if (!todosCodigos.contains(c)) todosCodigos.add(c);
        }
        synchronized (cancelledCodes) {
            for (String c : cancelledCodes) if (!todosCodigos.contains(c)) todosCodigos.add(c);
        }

        StringBuilder ticketsMapJson = new StringBuilder("{");
        boolean firstT = true;
        for (String c : todosCodigos) {
            NumeroDeTurno t = gestor.getTurno(c);
            if (t == null) continue;
            if (!firstT) ticketsMapJson.append(",");
            firstT = false;
            ticketsMapJson.append("\"").append(esc(c)).append("\":").append(serializarTicket(t));
        }
        ticketsMapJson.append("}");

        StringBuilder winJson = new StringBuilder("[");
        for (int i = 1; i <= 3; i++) {
            VentanillaInfo v = ventanillas.get(i);
            if (i > 1) winJson.append(",");
            EstadoVentanilla est = estadosVentanillas.getOrDefault(i, EstadoVentanilla.DISPONIBLE);
            String histJson;
            synchronized (v.history) {
                histJson = v.history.stream().map(h -> String.format(
                        "{\"code\":\"%s\",\"officeName\":\"%s\",\"tramite\":\"%s\",\"priority\":\"%s\",\"finishedAt\":\"%s\",\"duration\":\"%s\",\"derivedNote\":\"%s\"}",
                        esc(h.get("code")), esc(h.get("officeName")), esc(h.get("tramite")),
                        esc(h.get("priority")), esc(h.get("finishedAt")), esc(h.get("duration")), esc(h.get("derivedNote"))
                )).collect(Collectors.joining(","));
            }
            winJson.append(String.format(
                    "{\"id\":%d,\"name\":\"%s\",\"areaLabel\":\"%s\",\"operator\":\"%s\",\"enabled\":%s,\"status\":\"%s\",\"currentTicketCode\":%s,\"serviceStartTime\":%s,\"history\":[%s]}",
                    v.id, esc(v.name), esc(v.areaLabel), esc(v.operator), v.enabled, est.name(),
                    v.currentTicketCode == null ? "null" : "\"" + esc(v.currentTicketCode) + "\"",
                    v.serviceStartTime == null ? "null" : String.valueOf(v.serviceStartTime),
                    histJson));
        }
        winJson.append("]");

        String lastCalledJson = "null";
        if (lastCalled != null) {
            lastCalledJson = String.format(
                    "{\"ticketCode\":\"%s\",\"fullCode\":\"%s\",\"officeName\":\"%s\",\"tramite\":\"%s\",\"priority\":\"%s\",\"priorityReason\":\"%s\",\"windowId\":%s,\"windowName\":\"%s\",\"calledAt\":%s,\"isRecall\":%s}",
                    esc((String) lastCalled.get("ticketCode")),
                    esc((String) lastCalled.get("fullCode")),
                    esc((String) lastCalled.get("officeName")),
                    esc((String) lastCalled.get("tramite")),
                    esc((String) lastCalled.get("priority")),
                    esc((String) lastCalled.get("priorityReason")),
                    lastCalled.get("windowId"),
                    esc((String) lastCalled.get("windowName")),
                    lastCalled.get("calledAt"),
                    lastCalled.get("isRecall"));
        }

        String compJson;
        synchronized (completedCodes) {
            compJson = completedCodes.stream().map(c -> "\"" + esc(c) + "\"").collect(Collectors.joining(","));
        }
        String cancJson;
        synchronized (cancelledCodes) {
            cancJson = cancelledCodes.stream().map(c -> "\"" + esc(c) + "\"").collect(Collectors.joining(","));
        }
        String auditJson = auditLog.stream().limit(60).map(a -> String.format(
                "{\"time\":\"%s\",\"component\":\"%s\",\"detail\":\"%s\"}",
                esc(a.get("time")), esc(a.get("component")), esc(a.get("detail"))
        )).collect(Collectors.joining(","));

        return String.format(
                "{\"backend\":\"JAVA21\",\"mysqlConectado\":%s,\"version\":%d,\"chimeSeq\":%d,\"emisionPausada\":%s,\"autoWorkersActive\":false,"
                        + "\"atomicCorrelativo\":%d,\"queueSeqCounter\":%d,\"totalEmitidosSesion\":%d,\"totalRechazados503\":%d,\"totalRechazados409\":%d,\"totalRechazados429\":%d,\"deviceActiveCode\":%s,"
                        + "\"adelantosAntiInanicion\":%d,\"issuedFullCodes\":[],\"queueCodes\":[%s],\"ticketsByCode\":%s,"
                        + "\"completedCodes\":[%s],\"cancelledCodes\":[%s],\"windows\":%s,\"lastCalled\":%s,\"auditLog\":[%s]}",
                mysqlConectado,
                version.get(),
                chimeSeq.get(),
                generador.isEmisionPausada(),
                generador.getCorrelativoActual(),
                generador.getSecuenciaCola().get(),
                generador.getTotalEmitidos(),
                generador.getTotalRechazados503(),
                generador.getTotalRechazados409(),
                totalRechazados429.get(),
                deviceActiveCode == null ? "null" : "\"" + esc(deviceActiveCode) + "\"",
                gestor.getAdelantosAntiInanicion(),
                queueCodesJson,
                ticketsMapJson,
                compJson,
                cancJson,
                winJson,
                lastCalledJson,
                auditJson);
    }

    private String serializarTicket(NumeroDeTurno t) {
        EstadoTurno st = gestor.getEstadoTurno(t.getCodigo());
        Integer winId = ventanillaAsignadaMap.get(t.getCodigo());
        Long calledAt = llamadoEnMap.get(t.getCodigo());
        Long finAt = finalizadoEnMap.get(t.getCodigo());
        String estPrio = estadoPrioridadMap.getOrDefault(t.getCodigo(), "NO_APLICA");
        String nota = notasDerivacion.getOrDefault(t.getCodigo(), "");
        String qrPayload = qrPayloadMap.getOrDefault(t.getCodigo(), "");
        String officeId = mapearCodigoOficina(t.getOficina());

        return String.format(
                "{\"correlativo\":%d,\"queueSeq\":%d,\"code\":\"%s\",\"fullCode\":\"%s\",\"officeId\":\"%s\",\"officeName\":\"%s\","
                        + "\"tramite\":\"%s\",\"dni\":\"%s\",\"priority\":\"%s\",\"priorityReason\":\"%s\",\"priorityStatus\":\"%s\","
                        + "\"createdAt\":%d,\"status\":\"%s\",\"assignedWindowId\":%s,\"calledAt\":%s,\"finishedAt\":%s,"
                        + "\"derivedNote\":\"%s\",\"qrUrl\":\"/qrs/%s.png\",\"qrPayload\":\"%s\"}",
                t.getNumeroCorrelativo(),
                t.getOrdenCola(),
                esc(t.getCodigo()),
                esc(t.getCodigoCompleto()),
                esc(officeId),
                esc(t.getOficina()),
                esc(t.getTramite()),
                esc(t.getDni()),
                t.getPrioridad().name(),
                esc(t.getMotivoPrioridad()),
                esc(estPrio),
                t.getHoraEmision().toEpochMilli(),
                st != null ? st.name() : "EN_COLA",
                winId == null ? "null" : String.valueOf(winId),
                calledAt == null ? "null" : String.valueOf(calledAt),
                finAt == null ? "null" : String.valueOf(finAt),
                esc(nota),
                esc(t.getCodigo()),
                esc(qrPayload));
    }

    private void registrarBitacora(String componente, String detalle) {
        Map<String, String> item = Map.of(
                "time", LOG_FMT.format(Instant.now()),
                "component", componente,
                "detail", detalle
        );
        auditLog.add(0, item);
        while (auditLog.size() > 140) {
            auditLog.remove(auditLog.size() - 1);
        }
    }

    private static String mapearNombreOficina(String idOrName) {
        if (idOrName == null) return "Secretaría Académica";
        String up = idOrName.trim().toUpperCase();
        return switch (up) {
            case "SEC" -> "Secretaría Académica";
            case "TES" -> "Tesorería";
            case "REG" -> "Registros Académicos";
            case "BIE" -> "Bienestar Estudiantil";
            default -> idOrName;
        };
    }

    private static String mapearCodigoOficina(String oficina) {
        if (oficina == null) return "SEC";
        String up = oficina.trim().toUpperCase();
        if (up.startsWith("SEC")) return "SEC";
        if (up.startsWith("TES")) return "TES";
        if (up.startsWith("REG")) return "REG";
        if (up.startsWith("BIE")) return "BIE";
        return "SEC";
    }

    private void handleStatic(HttpExchange ex) throws IOException {
        String reqPath = ex.getRequestURI().getPath();
        if ("/".equals(reqPath)) reqPath = "/index.html";
        if ("/index.html".equals(reqPath)) {
            obtenerOCrearDeviceId(ex);
        }

        Path raiz = Path.of("").toAbsolutePath().normalize();
        Path destino = raiz.resolve(reqPath.substring(1)).normalize();
        if (!destino.startsWith(raiz) || !Files.exists(destino) || Files.isDirectory(destino)) {
            byte[] notFound = "404 Not Found".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(404, notFound.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(notFound); }
            return;
        }

        String contentType = "application/octet-stream";
        String lower = destino.toString().toLowerCase();
        if (lower.endsWith(".html")) contentType = "text/html; charset=utf-8";
        else if (lower.endsWith(".js")) contentType = "application/javascript; charset=utf-8";
        else if (lower.endsWith(".png")) contentType = "image/png";
        else if (lower.endsWith(".css")) contentType = "text/css; charset=utf-8";

        byte[] bytes = Files.readAllBytes(destino);
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream is = ex.getRequestBody()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Map<String, String> parseBody(String body) {
        Map<String, String> map = new HashMap<>();
        if (body == null || body.isBlank()) return map;
        for (String pair : body.split("&")) {
            int idx = pair.indexOf('=');
            if (idx > 0) {
                String k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8);
                String v = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
                map.put(k, v);
            }
        }
        return map;
    }

    private static void sendJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\r", " ")
                .replace("\n", " ");
    }

    public static void main(String[] args) throws Exception {
        ConfiguracionBD cfg = ConfiguracionBD.cargar();
        int puerto = args.length > 0 ? Integer.parseInt(args[0]) : cfg.getPuertoServidor();
        new ServidorWebTurnoDigital(cfg).iniciar(puerto);
    }
}
