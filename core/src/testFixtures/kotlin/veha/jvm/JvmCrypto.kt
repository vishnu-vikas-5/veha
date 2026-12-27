package veha.jvm

import com.goterl.lazysodium.LazySodiumJava
import com.goterl.lazysodium.SodiumJava
import veha.core.Crypto

object JvmCrypto { val crypto by lazy { Crypto(LazySodiumJava(SodiumJava())) } }
