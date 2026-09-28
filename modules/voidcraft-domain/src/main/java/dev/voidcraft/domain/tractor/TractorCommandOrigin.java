package dev.voidcraft.domain.tractor;

/**
 * Who is asking a tractor emitter to do something. Only {@link #SERVER} is ever honoured: a station
 * handler, the developer suite's server seat, or a scripted crew's server seat — every one of them a
 * station command that already passed the station pipeline. A client never reaches the system.
 */
public enum TractorCommandOrigin {

    /** Server-authored, after the station pipeline admitted the command. */
    SERVER,

    /** Anything a client claimed. Always refused. */
    CLIENT
}
