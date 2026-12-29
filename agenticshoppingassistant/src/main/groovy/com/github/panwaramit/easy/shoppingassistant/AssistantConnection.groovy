package com.github.panwaramit.easy.shoppingassistant

import de.hybris.platform.servicelayer.config.ConfigurationService
import groovy.transform.CompileStatic
import jakarta.annotation.Resource

import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import java.net.http.HttpClient
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.time.Duration

/**
 * How SAP Commerce proves who it is, and whom it trusts. Every secret comes from a property, never from the database.
 * Changed properties and files are used at once, so a certificate can be renewed without a restart.
 */
@CompileStatic
class AssistantConnection {

    static final String PREFIX = 'agenticshoppingassistant.'

    @Resource
    ConfigurationService configurationService

    private Ready ready

    /** Whether a key or a certificate is configured. Without one, the shop has no assistant. */
    boolean isConfigured() {
        return setting('key') || setting('certificate.path')
    }

    /** The value of the Authorization header for one address of the server. A certificate wins over a key. */
    String authorization(String audience) {
        SignedLogin login = current().login
        return 'Bearer ' + (login ? login.forAudience(audience) : setting('key'))
    }

    HttpClient getClient() {
        return current().client
    }

    /** The name that the shop gives the assistant on this site, or null. Too long or too short names are not used as they are, because the server refuses them. */
    String ownName(String site) {
        String name = (setting('name.' + site) ?: setting('name') ?: '').replaceAll(/[\s\p{Cntrl}]+/, ' ').trim()
        return name.length() < 2 ? null : name.take(60).trim()
    }

    private synchronized Ready current() {
        Path own = file('certificate.path')
        Path server = file('server.certificate.path')
        // Compared, never logged: it holds the password.
        List<Object> state = [own, own ? Files.getLastModifiedTime(own) : null, setting('certificate.password'),
                              setting('certificate.alias'), server, server ? Files.getLastModifiedTime(server) : null] as List<Object>
        if (ready?.state != state) {
            ready = build(state, own, server)
        }
        return ready
    }

    private Ready build(List<Object> state, Path own, Path server) {
        HttpClient.Builder client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER) // the proof is for one address only
                .connectTimeout(Duration.ofSeconds(5))
        SignedLogin login = null
        KeyManagerFactory keys = null
        TrustManagerFactory trust = null
        if (own) {
            char[] password = (setting('certificate.password') ?: '').toCharArray()
            KeyStore store = KeyStore.getInstance(own.toFile(), password)
            login = new SignedLogin(store, password, setting('certificate.alias'))
            // Also shown when the connection opens, for a gateway that asks for it (mutual TLS).
            keys = KeyManagerFactory.getInstance(KeyManagerFactory.defaultAlgorithm)
            keys.init(store, password)
        }
        if (server) {
            KeyStore store = KeyStore.getInstance(KeyStore.defaultType)
            store.load(null, null)
            server.toFile().withInputStream { InputStream input ->
                CertificateFactory.getInstance('X.509').generateCertificates(input).eachWithIndex { certificate, int i ->
                    store.setCertificateEntry("server-${i}", certificate)
                }
            }
            trust = TrustManagerFactory.getInstance(TrustManagerFactory.defaultAlgorithm)
            trust.init(store)
        }
        if (keys || trust) {
            SSLContext context = SSLContext.getInstance('TLS')
            context.init(keys?.keyManagers, trust?.trustManagers, null)
            client.sslContext(context)
        }
        return new Ready(state, client.build(), login)
    }

    /** An absolute path, or a file in the folder config/security. */
    private Path file(String name) {
        String path = setting(name)
        if (!path) {
            return null
        }
        Path found = Paths.get(path)
        if (!found.absolute) {
            found = Paths.get(configurationService.configuration.getString('HYBRIS_CONFIG_DIR', ''), 'security', path)
        }
        if (!Files.isReadable(found)) {
            throw new IllegalStateException("The file in the property ${PREFIX}${name} cannot be read")
        }
        return found
    }

    private String setting(String name) {
        return configurationService.configuration.getString(PREFIX + name, '')?.trim()
    }

    private static class Ready {
        final List<Object> state
        final HttpClient client
        final SignedLogin login

        Ready(List<Object> state, HttpClient client, SignedLogin login) {
            this.state = state
            this.client = client
            this.login = login
        }
    }
}
