package ir.amirab.downloader.history

import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Inet4Address

class LanPairingCode private constructor(
    val address: InetAddress,
    val port: Int,
    private val secret: ByteArray,
) {
    fun key(): ByteArray = secret.copyOf()

    fun encode(): String =
        "ABDM1:${address.hostAddress}:$port:" +
            SyncCrypto.encodeKey(secret)

    override fun toString(): String =
        "LanPairingCode(redacted)"

    companion object {
        fun create(
            address: InetAddress,
            port: Int,
            key: ByteArray,
        ): LanPairingCode {
            require(address is Inet4Address)
            require(
                address.isSiteLocalAddress ||
                    address.isLinkLocalAddress ||
                    address.isLoopbackAddress
            )
            require(port in 1..65535)
            require(key.size == 32)

            return LanPairingCode(
                address,
                port,
                key.copyOf(),
            )
        }

        fun decode(text: String): LanPairingCode {
            require(text.length <= 128)

            val parts = text.trim().split(":")

            require(parts.size == 4)
            require(parts[0] == "ABDM1")

            val octets = parts[1].split(".")

            require(octets.size == 4)

            val bytes = octets.map {
                require(it.length in 1..3)
                require(it.all { c -> c in '0'..'9' })

                val number = it.toInt()

                require(number in 0..255)

                number.toByte()
            }.toByteArray()

            val address = InetAddress.getByAddress(bytes)

            return create(
                address,
                parts[2].toInt(),
                SyncCrypto.decodeKey(parts[3]),
            )
        }

        fun localAddresses(): List<InetAddress> {
            val result = mutableListOf<InetAddress>()

            val interfaces =
                NetworkInterface.getNetworkInterfaces()
                    ?: return emptyList()

            while (interfaces.hasMoreElements()) {
                val network = interfaces.nextElement()

                if (!network.isUp || network.isLoopback) {
                    continue
                }

                val addresses = network.inetAddresses

                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()

                    if (
                        address is Inet4Address &&
                        address.isSiteLocalAddress
                    ) {
                        result.add(address)
                    }
                }
            }

            return result
                .distinctBy { it.hostAddress }
                .sortedBy { it.hostAddress }
        }
    }
}