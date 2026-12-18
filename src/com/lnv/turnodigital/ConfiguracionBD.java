package com.lnv.turnodigital;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Carga la configuración desde config.properties (si existe en entorno local)
 * o desde config.example.properties sin exponer credenciales reales en el código.
 */
public final class ConfiguracionBD {
    private final boolean habilitada;
    private final String url;
    private final String usuario;
    private final String clave;
    private final int puertoServidor;
    private final String carpetaQrs;

    private ConfiguracionBD(boolean habilitada, String url, String usuario, String clave, int puertoServidor, String carpetaQrs) {
        this.habilitada = habilitada;
        this.url = url;
        this.usuario = usuario;
        this.clave = clave;
        this.puertoServidor = puertoServidor;
        this.carpetaQrs = carpetaQrs;
    }

    public static ConfiguracionBD cargar() {
        Properties props = new Properties();
        Path local = Path.of("config.properties");
        Path ejemplo = Path.of("config.example.properties");
        Path elegido = Files.exists(local) ? local : (Files.exists(ejemplo) ? ejemplo : null);

        if (elegido != null) {
            try (InputStream in = Files.newInputStream(elegido)) {
                props.load(in);
            } catch (IOException ignored) {}
        }

        boolean hab = Boolean.parseBoolean(props.getProperty("db.habilitada", "true"));
        String url = props.getProperty("db.url",
                "jdbc:mysql://localhost:3306/lnv_turnodigital?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=America/Lima");
        String user = props.getProperty("db.usuario", "root");
        String pass = props.getProperty("db.clave", "");
        int puerto = Integer.parseInt(props.getProperty("server.puerto", "8080"));
        String qrs = props.getProperty("qr.carpeta", "qrs");

        return new ConfiguracionBD(hab, url, user, pass, puerto, qrs);
    }

    public boolean isHabilitada() { return habilitada; }
    public String getUrl() { return url; }
    public String getUsuario() { return usuario; }
    public String getClave() { return clave; }
    public int getPuertoServidor() { return puertoServidor; }
    public String getCarpetaQrs() { return carpetaQrs; }
}
