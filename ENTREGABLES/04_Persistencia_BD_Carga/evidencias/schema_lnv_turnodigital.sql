-- ============================================================================
-- LNV TurnoDigital — Esquema Relacional MySQL / MariaDB (Hito 5 · Semanas 14-15)
-- IESTP «Luis Negreiros Vega» · Equipo 03 · Taller de Programación Concurrente
-- ============================================================================

CREATE DATABASE IF NOT EXISTS lnv_turnodigital
  CHARACTER SET utf8mb4
  COLLATE utf8mb4_unicode_ci;

USE lnv_turnodigital;

-- 1. Catálogo oficial de oficinas
CREATE TABLE IF NOT EXISTS oficinas (
  id VARCHAR(10) NOT NULL PRIMARY KEY,
  nombre VARCHAR(100) NOT NULL,
  activa TINYINT(1) NOT NULL DEFAULT 1
) ENGINE=InnoDB;

INSERT INTO oficinas (id, nombre, activa) VALUES
  ('SEC', 'Secretaría Académica', 1),
  ('TES', 'Tesorería', 1),
  ('REG', 'Registros Académicos', 1),
  ('BIE', 'Bienestar Estudiantil', 1)
ON DUPLICATE KEY UPDATE nombre = VALUES(nombre), activa = VALUES(activa);

-- 2. Ventanillas de atención
CREATE TABLE IF NOT EXISTS ventanillas (
  id INT NOT NULL PRIMARY KEY,
  nombre VARCHAR(50) NOT NULL,
  area_label VARCHAR(100) NOT NULL,
  operador VARCHAR(100) NOT NULL,
  habilitada TINYINT(1) NOT NULL DEFAULT 1,
  estado VARCHAR(20) NOT NULL DEFAULT 'DISPONIBLE',
  turno_actual_codigo VARCHAR(20) NULL,
  actualizado_en TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB;

INSERT INTO ventanillas (id, nombre, area_label, operador, habilitada, estado, turno_actual_codigo) VALUES
  (1, 'Ventanilla 01', 'Secretaría y Bienestar · Apoyo General', 'Sra. Marisol Quispe', 1, 'DISPONIBLE', NULL),
  (2, 'Ventanilla 02', 'Tesorería · Apoyo General', 'Sr. Ricardo Huamán', 1, 'DISPONIBLE', NULL),
  (3, 'Ventanilla 03', 'Registros · Apoyo General', 'Srta. Carla Salazar', 1, 'DISPONIBLE', NULL)
ON DUPLICATE KEY UPDATE nombre = VALUES(nombre), area_label = VALUES(area_label), operador = VALUES(operador);

-- 3. Turnos emitidos (invariantes de unicidad y prioridad)
CREATE TABLE IF NOT EXISTS turnos (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  correlativo INT NOT NULL,
  orden_cola BIGINT NOT NULL,
  codigo VARCHAR(20) NOT NULL,
  codigo_completo VARCHAR(40) NOT NULL,
  oficina_id VARCHAR(10) NOT NULL,
  tramite VARCHAR(150) NOT NULL,
  dni VARCHAR(20) NULL,
  prioridad ENUM('PREFERENCIAL', 'REGULAR') NOT NULL DEFAULT 'REGULAR',
  motivo_prioridad VARCHAR(120) NULL,
  estado_prioridad VARCHAR(35) NOT NULL DEFAULT 'NO_APLICA',
  estado ENUM('EN_COLA', 'LLAMANDO', 'ATENDIENDO', 'FINALIZADO', 'CANCELADO') NOT NULL DEFAULT 'EN_COLA',
  ventanilla_id INT NULL,
  nota_derivacion VARCHAR(150) NULL,
  qr_payload VARCHAR(255) NULL,
  creado_en TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  llamado_en TIMESTAMP NULL,
  finalizado_en TIMESTAMP NULL,
  CONSTRAINT uk_turnos_codigo UNIQUE (codigo),
  CONSTRAINT uk_turnos_codigo_completo UNIQUE (codigo_completo),
  CONSTRAINT fk_turnos_oficina FOREIGN KEY (oficina_id) REFERENCES oficinas(id),
  CONSTRAINT fk_turnos_ventanilla FOREIGN KEY (ventanilla_id) REFERENCES ventanillas(id),
  INDEX idx_turnos_cola (estado, prioridad, orden_cola),
  INDEX idx_turnos_dni_estado (dni, estado)
) ENGINE=InnoDB;

-- 4. Registro de lecturas y validaciones QR (ZXing)
CREATE TABLE IF NOT EXISTS validaciones_qr (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  turno_codigo VARCHAR(20) NOT NULL,
  resultado VARCHAR(35) NOT NULL,
  detalle VARCHAR(255) NOT NULL,
  validado_en TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  INDEX idx_qr_codigo (turno_codigo)
) ENGINE=InnoDB;

-- 5. Bitácora de auditoría concurrente y transacciones
CREATE TABLE IF NOT EXISTS bitacora_eventos (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  componente VARCHAR(50) NOT NULL,
  detalle VARCHAR(500) NOT NULL,
  creado_en TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB;

-- 6. Control de recuperación de correlativo ante corte eléctrico
CREATE TABLE IF NOT EXISTS sesion_control (
  id INT NOT NULL PRIMARY KEY,
  ultimo_correlativo INT NOT NULL DEFAULT 0,
  ultima_secuencia_cola BIGINT NOT NULL DEFAULT 0,
  emision_pausada TINYINT(1) NOT NULL DEFAULT 0,
  actualizado_en TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB;

INSERT INTO sesion_control (id, ultimo_correlativo, ultima_secuencia_cola, emision_pausada)
VALUES (1, 0, 0, 0)
ON DUPLICATE KEY UPDATE id = VALUES(id);

-- Consultas SQL de verificación de estado final (para bitácora del Hito 5):
-- SELECT estado, COUNT(*) AS total FROM turnos GROUP BY estado;
-- SELECT COUNT(*) AS total_emitidos, COUNT(DISTINCT codigo) AS codigos_unicos FROM turnos;
-- SELECT * FROM bitacora_eventos ORDER BY id DESC LIMIT 20;
