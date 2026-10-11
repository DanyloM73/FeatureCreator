package com.danylom73.adapter.cli

interface CliTerminal {
    fun println(message: String = "")
    fun error(message: String)
}

class SystemCliTerminal : CliTerminal {
    override fun println(message: String) = kotlin.io.println(message)

    override fun error(message: String) = System.err.println(message)
}
