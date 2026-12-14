package motosync.security

/** Caches only validated wire bytes. An accepted empty street supersedes an earlier name. */
class ReconnectSettings {
    private var street: ByteArray? = null
    private var strength: ByteArray? = null

    fun rememberStreet(bytes: ByteArray): BlePayloadError {
        val result = BlePayloadValidation.validate(BlePayloadKind.Street, bytes)
        if (result == BlePayloadError.None) street = bytes.copyOf()
        return result
    }

    fun rememberStrength(bytes: ByteArray): BlePayloadError {
        val result = BlePayloadValidation.validate(BlePayloadKind.VibrationStrength, bytes)
        if (result == BlePayloadError.None) strength = bytes.copyOf()
        return result
    }

    fun clearStreet() { street = null }
    fun streetForReconnect(): ByteArray? = street?.copyOf()
    fun strengthForReconnect(): ByteArray? = strength?.copyOf()
}
