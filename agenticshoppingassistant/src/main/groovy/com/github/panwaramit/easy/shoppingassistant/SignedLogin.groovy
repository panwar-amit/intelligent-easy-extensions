package com.github.panwaramit.easy.shoppingassistant

import groovy.json.JsonOutput
import groovy.transform.CompileStatic

import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate
import java.security.interfaces.ECPrivateKey

/**
 * A short login that is signed with the private key of a certificate (JWT, RFC 7519).
 * The server holds the certificate and checks the signature. The private key never leaves SAP Commerce.
 */
@CompileStatic
class SignedLogin {

    private static final long SECONDS = 60

    private final PrivateKey key
    private final X509Certificate certificate

    /** Takes the named entry of the key store, or the only one that has a private key. */
    SignedLogin(KeyStore store, char[] password, String alias) {
        List<String> found = alias ? [alias] : Collections.list(store.aliases()).findAll { String it -> store.isKeyEntry(it) }
        if (found.size() != 1) {
            throw new IllegalStateException("The key store has ${found.size()} private keys. Name one in ${AssistantConnection.PREFIX}certificate.alias")
        }
        key = (PrivateKey) store.getKey(found.first(), password)
        certificate = (X509Certificate) store.getCertificate(found.first())
        if (key == null || certificate == null) {
            throw new IllegalStateException("The key store has no private key with the alias ${found.first()}")
        }
        certificate.checkValidity()
    }

    /** The login for one address. It is of no use at any other. */
    String forAudience(String audience) {
        certificate.checkValidity()
        long now = System.currentTimeMillis().intdiv(1000L) as long
        String thumbprint = base64(MessageDigest.getInstance('SHA-256').digest(certificate.encoded))
        String head = part(['alg': algorithm(), 'typ': 'JWT', 'x5t#S256': thumbprint])
        String body = part(['aud': audience, 'iat': now, 'exp': now + SECONDS, 'jti': UUID.randomUUID().toString()])
        Signature signature = Signature.getInstance(javaName())
        signature.initSign(key)
        signature.update("${head}.${body}".toString().getBytes(StandardCharsets.US_ASCII))
        return "${head}.${body}.${base64(signature.sign())}"
    }

    private String algorithm() {
        if (key instanceof ECPrivateKey) {
            return ((ECPrivateKey) key).params.order.bitLength() > 256 ? 'ES384' : 'ES256'
        }
        return 'RS256'
    }

    private String javaName() {
        return ['RS256': 'SHA256withRSA', 'ES256': 'SHA256withECDSAinP1363Format', 'ES384': 'SHA384withECDSAinP1363Format'][algorithm()]
    }

    private static String part(Map<String, Object> content) {
        return base64(JsonOutput.toJson(content).getBytes(StandardCharsets.UTF_8))
    }

    private static String base64(byte[] bytes) {
        return Base64.urlEncoder.withoutPadding().encodeToString(bytes)
    }
}
