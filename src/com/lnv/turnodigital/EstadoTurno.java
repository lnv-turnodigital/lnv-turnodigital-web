package com.lnv.turnodigital;

/**
 * Estados del ciclo de vida de un turno en la cola y ventanillas.
 */
public enum EstadoTurno {
    EN_COLA,
    LLAMANDO,
    ATENDIENDO,
    FINALIZADO,
    CANCELADO
}
