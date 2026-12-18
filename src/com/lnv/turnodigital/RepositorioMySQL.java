package com.lnv.turnodigital;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Capa de persistencia JDBC (MySQL / MariaDB) con manejo explícito de transacciones
 * (setAutoCommit(false), commit y rollback) para garantizar consistencia e invariantes
 * entre memoria Java 21 y base de datos bajo concurrencia.
 */
public class RepositorioMySQL {
    private final ConfiguracionBD config;

    public record ResumenEstadoBD(
            int totalEmitidos,
            int codigosUnicos,
            Map<String, Integer> porEstado,
            int ultimoCorrelativoSesion) {}

    public RepositorioMySQL(ConfiguracionBD config) {
        this.config = config;
    }

    public Connection abrirConexion() throws SQLException {
        return DriverManager.getConnection(config.getUrl(), config.getUsuario(), config.getClave());
    }

    public boolean probarConexion() {
        if (!config.isHabilitada()) return false;
        try (Connection conn = abrirConexion()) {
            return conn.isValid(2);
        } catch (SQLException ex) {
            return false;
        }
    }

    /**
     * Crea la base de datos y las tablas desde sql/schema_lnv_turnodigital.sql si aún no existen.
     */
    public void inicializarEsquemaDesdeSql() throws Exception {
        String baseUrl = config.getUrl().replaceFirst("/lnv_turnodigital", "/");
        try (Connection rootConn = DriverManager.getConnection(baseUrl, config.getUsuario(), config.getClave());
             Statement st = rootConn.createStatement()) {
            String sql = Files.readString(Path.of("sql", "schema_lnv_turnodigital.sql"));
            for (String bloque : sql.split(";")) {
                String limpio = bloque.replaceAll("(?m)^--.*$", "").trim();
                if (!limpio.isEmpty()) {
                    st.execute(limpio);
                }
            }
        }
    }

    public void limpiarDatosPrueba() throws SQLException {
        try (Connection conn = abrirConexion()) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("UPDATE ventanillas SET estado='DISPONIBLE', habilitada=1, turno_actual_codigo=NULL");
                st.executeUpdate("DELETE FROM validaciones_qr");
                st.executeUpdate("DELETE FROM bitacora_eventos");
                st.executeUpdate("DELETE FROM turnos");
                st.executeUpdate("UPDATE sesion_control SET ultimo_correlativo=0, ultima_secuencia_cola=0, emision_pausada=0 WHERE id=1");
                conn.commit();
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        }
    }

    /**
     * Registra un turno emitido de forma transaccional:
     * 1) Valida unicidad de DNI activo en BD (FOR UPDATE),
     * 2) Inserta en turnos,
     * 3) Actualiza sesion_control y bitacora_eventos,
     * 4) Ejecuta COMMIT o ROLLBACK ante fallo.
     */
    public boolean registrarEmisionTransaccional(NumeroDeTurno turno, String qrPayload) throws SQLException {
        final int maxIntentos = 5;
        for (int intento = 1; intento <= maxIntentos; intento++) {
            try (Connection conn = abrirConexion()) {
                // READ_COMMITTED evita gap-locks en InnoDB bajo ráfagas concurrentes de 20-50 hilos
                conn.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                conn.setAutoCommit(false);
                try {
                    if (!turno.getDni().isEmpty()) {
                        String sqlCheckDni = "SELECT codigo FROM turnos WHERE dni = ? AND estado IN ('EN_COLA','LLAMANDO','ATENDIENDO') FOR UPDATE";
                        try (PreparedStatement ps = conn.prepareStatement(sqlCheckDni)) {
                            ps.setString(1, turno.getDni());
                            try (ResultSet rs = ps.executeQuery()) {
                                if (rs.next()) {
                                    conn.rollback();
                                    return false;
                                }
                            }
                        }
                    }

                    String sqlInsert = """
                            INSERT INTO turnos
                            (correlativo, orden_cola, codigo, codigo_completo, oficina_id, tramite, dni,
                             prioridad, motivo_prioridad, estado_prioridad, estado, qr_payload, creado_en)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'EN_COLA', ?, ?)
                            """;
                    String officeCode = mapearCodigoOficina(turno.getOficina());
                    try (PreparedStatement ps = conn.prepareStatement(sqlInsert)) {
                        ps.setInt(1, turno.getNumeroCorrelativo());
                        ps.setLong(2, turno.getOrdenCola());
                        ps.setString(3, turno.getCodigo());
                        ps.setString(4, turno.getCodigoCompleto());
                        ps.setString(5, officeCode);
                        ps.setString(6, turno.getTramite());
                        if (turno.getDni().isEmpty()) ps.setNull(7, Types.VARCHAR);
                        else ps.setString(7, turno.getDni());
                        ps.setString(8, turno.getPrioridad().name());
                        if (turno.getMotivoPrioridad().isEmpty()) ps.setNull(9, Types.VARCHAR);
                        else ps.setString(9, turno.getMotivoPrioridad());
                        ps.setString(10, turno.getPrioridad() == PrioridadTurno.PREFERENCIAL ? "PENDIENTE_VALIDACION" : "NO_APLICA");
                        ps.setString(11, qrPayload);
                        ps.setTimestamp(12, Timestamp.from(turno.getHoraEmision()));
                        ps.executeUpdate();
                    }

                    String sqlControl = """
                            UPDATE sesion_control
                            SET ultimo_correlativo = GREATEST(ultimo_correlativo, ?),
                                ultima_secuencia_cola = GREATEST(ultima_secuencia_cola, ?)
                            WHERE id = 1
                            """;
                    try (PreparedStatement ps = conn.prepareStatement(sqlControl)) {
                        ps.setInt(1, turno.getNumeroCorrelativo());
                        ps.setLong(2, turno.getOrdenCola());
                        ps.executeUpdate();
                    }

                    insertarBitacora(conn, "RepositorioMySQL",
                            "COMMIT emisión " + turno.getCodigo() + " [" + turno.getPrioridad() + "]");

                    conn.commit();
                    return true;
                } catch (SQLException ex) {
                    try { conn.rollback(); } catch (SQLException ignored) {}
                    boolean esDeadlock = "40001".equals(ex.getSQLState()) || ex.getErrorCode() == 1213;
                    if (esDeadlock && intento < maxIntentos) {
                        continue;
                    }
                    throw ex;
                }
            }
        }
        return false;
    }

    public void actualizarEstadoTurnoTransaccional(
            String codigo,
            EstadoTurno nuevoEstado,
            Integer ventanillaId,
            PrioridadTurno prioridad,
            String estadoPrioridad,
            String nota) throws SQLException {

        try (Connection conn = abrirConexion()) {
            conn.setAutoCommit(false);
            try {
                String sqlTurno = """
                        UPDATE turnos
                        SET estado = ?,
                            ventanilla_id = ?,
                            prioridad = COALESCE(?, prioridad),
                            estado_prioridad = COALESCE(?, estado_prioridad),
                            nota_derivacion = COALESCE(?, nota_derivacion),
                            llamado_en = CASE WHEN ? = 'LLAMANDO' THEN CURRENT_TIMESTAMP ELSE llamado_en END,
                            finalizado_en = CASE WHEN ? IN ('FINALIZADO','CANCELADO') THEN CURRENT_TIMESTAMP ELSE finalizado_en END
                        WHERE codigo = ?
                        """;
                try (PreparedStatement ps = conn.prepareStatement(sqlTurno)) {
                    ps.setString(1, nuevoEstado.name());
                    if (ventanillaId == null) ps.setNull(2, Types.INTEGER);
                    else ps.setInt(2, ventanillaId);
                    if (prioridad == null) ps.setNull(3, Types.VARCHAR);
                    else ps.setString(3, prioridad.name());
                    if (estadoPrioridad == null) ps.setNull(4, Types.VARCHAR);
                    else ps.setString(4, estadoPrioridad);
                    if (nota == null) ps.setNull(5, Types.VARCHAR);
                    else ps.setString(5, nota);
                    ps.setString(6, nuevoEstado.name());
                    ps.setString(7, nuevoEstado.name());
                    ps.setString(8, codigo);
                    ps.executeUpdate();
                }

                if (ventanillaId != null) {
                    String estadoVent = (nuevoEstado == EstadoTurno.LLAMANDO) ? "LLAMANDO"
                            : (nuevoEstado == EstadoTurno.ATENDIENDO) ? "ATENDIENDO" : "DISPONIBLE";
                    String turnoActual = (nuevoEstado == EstadoTurno.LLAMANDO || nuevoEstado == EstadoTurno.ATENDIENDO)
                            ? codigo : null;
                    try (PreparedStatement psV = conn.prepareStatement(
                            "UPDATE ventanillas SET estado = ?, turno_actual_codigo = ? WHERE id = ?")) {
                        psV.setString(1, estadoVent);
                        if (turnoActual == null) psV.setNull(2, Types.VARCHAR);
                        else psV.setString(2, turnoActual);
                        psV.setInt(3, ventanillaId);
                        psV.executeUpdate();
                    }
                }

                insertarBitacora(conn, "RepositorioMySQL",
                        "COMMIT estado " + codigo + " -> " + nuevoEstado + (ventanillaId != null ? " (V0" + ventanillaId + ")" : ""));
                conn.commit();
            } catch (SQLException ex) {
                try { conn.rollback(); } catch (SQLException ignored) {}
                throw ex;
            }
        }
    }

    public void registrarValidacionQR(String codigoTurno, ServicioQR.ResultadoValidacionQR res, String detalle) throws SQLException {
        try (Connection conn = abrirConexion()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO validaciones_qr (turno_codigo, resultado, detalle) VALUES (?, ?, ?)")) {
                    ps.setString(1, codigoTurno == null ? "DESCONOCIDO" : codigoTurno);
                    ps.setString(2, res.name());
                    ps.setString(3, detalle);
                    ps.executeUpdate();
                }
                insertarBitacora(conn, "ServicioQR-BD", "Validación QR " + codigoTurno + ": " + res);
                conn.commit();
            } catch (SQLException ex) {
                try { conn.rollback(); } catch (SQLException ignored) {}
                throw ex;
            }
        }
    }

    /**
     * Prueba obligatoria del Hito 5: provoca una falla controlada dentro de una transacción
     * después de insertar una fila válida en bitacora_eventos y verifica que ROLLBACK la revierta por completo.
     */
    public boolean probarFallaControladaConRollback(String marcaPrueba) throws SQLException {
        int antes = contarBitacoraPorMarca(marcaPrueba);
        boolean rollbackEjecutado = false;

        try (Connection conn = abrirConexion()) {
            conn.setAutoCommit(false);
            try {
                // Paso 1 válido dentro de la transacción
                insertarBitacora(conn, "PruebaRollback", marcaPrueba);

                // Paso 2: falla controlada por violación de clave foránea (oficina_id='XXX' inexistente)
                try (PreparedStatement psFail = conn.prepareStatement(
                        "INSERT INTO turnos (correlativo, orden_cola, codigo, codigo_completo, oficina_id, tramite) "
                                + "VALUES (9999, 9999, 'ERR-999', 'ERR-2026-999', 'XXX', 'Falla controlada')")) {
                    psFail.executeUpdate();
                }

                conn.commit();
            } catch (SQLException fallaEsperada) {
                conn.rollback();
                rollbackEjecutado = true;
            }
        }

        int despues = contarBitacoraPorMarca(marcaPrueba);
        return rollbackEjecutado && (antes == despues);
    }

    private int contarBitacoraPorMarca(String marca) throws SQLException {
        try (Connection conn = abrirConexion();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM bitacora_eventos WHERE detalle = ?")) {
            ps.setString(1, marca);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    public ResumenEstadoBD consultarResumenEstadoBD() throws SQLException {
        Map<String, Integer> porEstado = new LinkedHashMap<>();
        int total = 0;
        int unicos = 0;
        int ultCorr = 0;

        try (Connection conn = abrirConexion();
             Statement st = conn.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*), COUNT(DISTINCT codigo) FROM turnos")) {
                if (rs.next()) {
                    total = rs.getInt(1);
                    unicos = rs.getInt(2);
                }
            }
            try (ResultSet rs = st.executeQuery("SELECT estado, COUNT(*) FROM turnos GROUP BY estado ORDER BY estado")) {
                while (rs.next()) {
                    porEstado.put(rs.getString(1), rs.getInt(2));
                }
            }
            try (ResultSet rs = st.executeQuery("SELECT ultimo_correlativo FROM sesion_control WHERE id = 1")) {
                if (rs.next()) {
                    ultCorr = rs.getInt(1);
                }
            }
        }
        return new ResumenEstadoBD(total, unicos, porEstado, ultCorr);
    }

    private static void insertarBitacora(Connection conn, String componente, String detalle) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO bitacora_eventos (componente, detalle) VALUES (?, ?)")) {
            ps.setString(1, componente);
            ps.setString(2, detalle);
            ps.executeUpdate();
        }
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
}
