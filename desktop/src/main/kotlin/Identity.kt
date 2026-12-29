package com.fluxsend.desktop

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.ECGenParameterSpec
import java.util.Date

/** Certificado novo a cada execução: o celular só confia na impressão digital do QR. */
fun newIdentity(): KeyStore {
    val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        .generateKeyPair()
    val now = System.currentTimeMillis()
    val dn = X500Name("CN=FluxSend")
    val cert = JcaX509CertificateConverter().getCertificate(
        JcaX509v3CertificateBuilder(dn, BigInteger.valueOf(now), Date(now - 86_400_000),
            Date(now + 365L * 86_400_000), dn, pair.public)
            .build(JcaContentSignerBuilder("SHA256withECDSA").build(pair.private)))
    return KeyStore.getInstance("PKCS12").apply {
        load(null)
        setKeyEntry("tls", pair.private, CharArray(0), arrayOf(cert))
    }
}
