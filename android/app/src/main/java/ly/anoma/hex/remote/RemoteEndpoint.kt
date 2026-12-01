package ly.anoma.hex.remote

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.InetAddress
import java.net.URI

/** A server the person chose. HTTP is an explicit choice for a private LAN or an existing VPN;
 * HTTPS uses Android's normal certificate validation. No VPN software is installed or invoked. */
internal class RemoteEndpoint private constructor(val url: HttpUrl, val allowHttp: Boolean) {
    companion object {
        fun parse(address: String, allowHttp: Boolean = false): RemoteEndpoint {
            val input = address.trim()
            val url = (if ("://" in input) input else "https://$input").toHttpUrlOrNull()
                ?: throw RemoteFailure(RemoteProblem.Address)
            if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null ||
                url.encodedPath != "/" || (url.scheme == "http" && !allowHttp)) throw RemoteFailure(RemoteProblem.Address)
            // OkHttp skips Dns.lookup for literal IPs. Check these here as well as checking all hostname answers.
            if (url.scheme == "http" && (':' in url.host || url.host.matches(Regex("[0-9.]+"))) &&
                !privateAddress(InetAddress.getByName(url.host))) throw RemoteFailure(RemoteProblem.Address)
            return RemoteEndpoint(url, allowHttp)
        }

        /** Carl's existing QR format. A scan only fills the form; it never pairs or sends audio. */
        fun pairingLink(value: String): Pair<String, String>? = runCatching {
            val uri = URI(value.trim())
            if (uri.scheme != "hex-dictation" || uri.host != "pair") return null
            val query = uri.rawQuery.orEmpty().split('&').mapNotNull {
                val parts = it.split('=', limit = 2)
                if (parts.size != 2) null else java.net.URLDecoder.decode(parts[0], "UTF-8") to
                    java.net.URLDecoder.decode(parts[1], "UTF-8")
            }
            if (query.count { it.first == "host" } != 1 || query.count { it.first == "code" } != 1) return null
            val host = query.first { it.first == "host" }.second
            val code = query.first { it.first == "code" }.second
            if (host.length > 2048 || code.length > 64 || host.isBlank() || code.isBlank()) null else host to code
        }.getOrNull()

        /** Check the addresses actually used by the socket, including DNS answers, not just the typed hostname. */
        fun privateAddress(address: InetAddress): Boolean {
            if (address.isLoopbackAddress || address.isSiteLocalAddress) return true
            val bytes = address.address
            return when (bytes.size) {
                4 -> (bytes[0].toInt() and 255) == 100 && (bytes[1].toInt() and 255) in 64..127
                16 -> (bytes[0].toInt() and 254) == 252 // IPv6 unique-local addresses, including private VPNs.
                else -> false
            }
        }
    }
}

internal enum class RemoteProblem { Address, Unreachable, Timeout, PairingCode, NotPaired, Busy, Model, Response, Cancelled, Storage, Unsupported }
internal class RemoteFailure(val problem: RemoteProblem) : java.io.IOException(problem.name)

/** Deliberately not a data class: generated toString must never expose a device token. */
internal class RemoteTarget(val address: String, val machineId: String, val name: String, val token: String,
                            val allowHttp: Boolean, val fallback: Boolean) {
    override fun toString() = "RemoteTarget(redacted)"
}
