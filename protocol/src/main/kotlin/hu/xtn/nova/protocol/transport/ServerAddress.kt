package hu.xtn.nova.protocol.transport

/** Where one of Viber's message servers is. All of them serve every account. */
data class ServerAddress(val host: String, val port: Int = DEFAULT_PORT) {
    override fun toString() = if (port == DEFAULT_PORT) host else "$host:$port"

    companion object {
        const val DEFAULT_PORT = 5242

        /** In the order in which they are tried. */
        val KNOWN = listOf(ServerAddress("52.0.252.2"), ServerAddress("52.0.252.3"), ServerAddress("aloha.viber.com"))

        /** Reads "host" or "host:port". */
        fun parse(text: String): ServerAddress? {
            val host = text.trim().substringBefore(':')
            if (!HOST.matches(host)) return null
            if (':' !in text) return ServerAddress(host)
            val port = text.trim().substringAfter(':').toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            return ServerAddress(host, port)
        }

        private val HOST = Regex("[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?")
    }
}
