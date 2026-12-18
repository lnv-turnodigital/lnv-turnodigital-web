package com.lnv.turnodigital;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.EncodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.NotFoundException;
import com.google.zxing.Result;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Hito 4 (Semana 13 · Ficha 03 Parte B):
 * Generación y lectura real de códigos QR con ZXing (core + javase) en Java 21,
 * con verificación de firma, control de lecturas duplicadas e inválidas bajo concurrencia.
 */
public class ServicioQR {
    private static final String SECRETO_FIRMA = "LNV-TURNO-2026-II-EQ03";

    public enum ResultadoValidacionQR {
        VALIDO,
        DUPLICADO,
        CANCELADO_O_NO_AUTORIZADO,
        INVALIDO_O_ALTERADO
    }

    public record RespuestaQR(
            ResultadoValidacionQR estado,
            String codigoTurno,
            String contenidoLeido,
            String detalle) {}

    private final Path carpetaQrs;
    private final ConcurrentHashMap<String, Integer> lecturasPorCodigo = new ConcurrentHashMap<>();
    private final ReentrantLock lockValidacion = new ReentrantLock(true);

    public ServicioQR(Path carpetaQrs) {
        this.carpetaQrs = carpetaQrs;
    }

    public String construirPayload(NumeroDeTurno turno) {
        String base = String.join("|",
                "LNV",
                turno.getCodigo(),
                turno.getCodigoCompleto(),
                turno.getOficina(),
                turno.getPrioridad().name());
        return base + "|" + calcularFirma(base);
    }

    public Path generarQR(NumeroDeTurno turno) throws Exception {
        Files.createDirectories(carpetaQrs);
        String payload = construirPayload(turno);

        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
        hints.put(EncodeHintType.MARGIN, 1);

        BitMatrix matrix = new MultiFormatWriter().encode(payload, BarcodeFormat.QR_CODE, 260, 260, hints);
        Path destino = carpetaQrs.resolve(turno.getCodigo() + ".png");
        MatrixToImageWriter.writeToPath(matrix, "PNG", destino);
        return destino;
    }

    public String decodificarImagen(BufferedImage imagen) throws Exception {
        if (imagen == null) {
            throw new IllegalArgumentException("Imagen inválida o vacía.");
        }
        LuminanceSource source = new BufferedImageLuminanceSource(imagen);
        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        hints.put(DecodeHintType.CHARACTER_SET, "UTF-8");
        Result result = new MultiFormatReader().decode(bitmap, hints);
        return result.getText();
    }

    public String leerQR(Path archivoPng) throws Exception {
        return decodificarImagen(ImageIO.read(archivoPng.toFile()));
    }

    public RespuestaQR leerYValidarImagen(BufferedImage imagen, GestorColas gestorColas) {
        try {
            String contenido = decodificarImagen(imagen);
            return validarContenidoQR(contenido, gestorColas);
        } catch (NotFoundException nf) {
            return new RespuestaQR(ResultadoValidacionQR.INVALIDO_O_ALTERADO, null, "",
                    "No se detectó ningún código QR legible en la imagen.");
        } catch (Exception ex) {
            return new RespuestaQR(ResultadoValidacionQR.INVALIDO_O_ALTERADO, null, "",
                    "No se pudo decodificar el QR: " + ex.getMessage());
        }
    }

    public RespuestaQR validarContenidoQR(String payload, GestorColas gestorColas) {
        if (payload == null || payload.isBlank()) {
            return new RespuestaQR(ResultadoValidacionQR.INVALIDO_O_ALTERADO, null, "", "Contenido QR vacío.");
        }
        String[] partes = payload.split("\\|");
        if (partes.length != 6 || !"LNV".equals(partes[0])) {
            return new RespuestaQR(ResultadoValidacionQR.INVALIDO_O_ALTERADO, null, payload,
                    "Formato de QR no reconocido para LNV TurnoDigital.");
        }

        String base = String.join("|", partes[0], partes[1], partes[2], partes[3], partes[4]);
        String firmaEsperada = calcularFirma(base);
        if (!firmaEsperada.equals(partes[5])) {
            return new RespuestaQR(ResultadoValidacionQR.INVALIDO_O_ALTERADO, partes[1], payload,
                    "Firma de integridad inválida (QR adulterado).");
        }

        String codigo = partes[1];
        lockValidacion.lock();
        try {
            EstadoTurno estado = gestorColas.getEstadoTurno(codigo);
            if (estado == null || estado == EstadoTurno.CANCELADO) {
                return new RespuestaQR(ResultadoValidacionQR.CANCELADO_O_NO_AUTORIZADO, codigo, payload,
                        estado == EstadoTurno.CANCELADO
                                ? "Turno cancelado: acceso no autorizado."
                                : "Turno no existe en la sesión activa.");
            }

            int conteoPrevio = lecturasPorCodigo.getOrDefault(codigo, 0);
            if (conteoPrevio >= 1) {
                lecturasPorCodigo.put(codigo, conteoPrevio + 1);
                return new RespuestaQR(ResultadoValidacionQR.DUPLICADO, codigo, payload,
                        "QR ya validado anteriormente (lectura #" + (conteoPrevio + 1) + ").");
            }

            lecturasPorCodigo.put(codigo, 1);
            return new RespuestaQR(ResultadoValidacionQR.VALIDO, codigo, payload,
                    "QR auténtico · Estado actual del turno: " + estado);
        } finally {
            lockValidacion.unlock();
        }
    }

    public RespuestaQR leerYValidarArchivo(Path archivoPng, GestorColas gestorColas) {
        try {
            return leerYValidarImagen(ImageIO.read(archivoPng.toFile()), gestorColas);
        } catch (Exception ex) {
            return new RespuestaQR(ResultadoValidacionQR.INVALIDO_O_ALTERADO, null, "",
                    "No se pudo decodificar el QR: " + ex.getMessage());
        }
    }

    private static String calcularFirma(String base) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((base + "|" + SECRETO_FIRMA).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 12).toUpperCase();
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 no disponible", ex);
        }
    }
}
