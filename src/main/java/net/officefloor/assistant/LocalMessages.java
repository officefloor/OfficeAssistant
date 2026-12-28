package net.officefloor.assistant;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * <p>
 * Reads the messages the person's application sent people while running on this
 * computer, such as emails, which its stand ins catch so nobody receives them.
 * <p>
 * OfficeBuild describes in <code>run.json</code> where they are listed, on the
 * application's own origin, only when the application can send any.
 *
 * @author Daniel Sagenschneider
 */
final class LocalMessages {

	/**
	 * Longest to wait for the application.
	 */
	private static final int TIMEOUT = 5000;

	/**
	 * Most read of the list.
	 */
	private static final int MAX_BYTES = 32 * 1024 * 1024;

	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * Reads the messages.
	 *
	 * @param address     Address of the application.
	 * @param certificate Certificate of the application, the only one trusted,
	 *                    beside its <code>run.json</code>.
	 * @return List of the messages, newest first, or <code>null</code> when the
	 *         application can send none.
	 * @throws IOException If fails to read them.
	 */
	static JsonNode read(String address, Path certificate) throws IOException {
		Path run = (certificate == null) ? null : certificate.resolveSibling(Application.RUN_FILE);
		if ((run == null) || !Files.isRegularFile(run)) {
			return null;
		}
		String path;
		try {
			path = mapper.readTree(Files.readString(run)).path("messages").asString("");
		} catch (RuntimeException ex) {
			throw new IOException("The run is still being described", ex);
		}
		if (!path.startsWith("/.local/")) {
			return null;
		}
		HttpURLConnection connection = (HttpURLConnection) URI.create(address + path).toURL().openConnection();
		if (connection instanceof HttpsURLConnection https) {
			try {
				https.setSSLSocketFactory(trusting(certificate).getSocketFactory());
			} catch (GeneralSecurityException ex) {
				throw new IOException("The application's certificate could not be read", ex);
			}
		}
		connection.setConnectTimeout(TIMEOUT);
		connection.setReadTimeout(TIMEOUT);
		connection.setInstanceFollowRedirects(false);
		try {
			if (connection.getResponseCode() != 200) {
				throw new IOException("The messages were answered with " + connection.getResponseCode());
			}
			byte[] body;
			try (InputStream input = connection.getInputStream()) {
				body = input.readNBytes(MAX_BYTES);
			}
			return mapper.readTree(body).path("messages");
		} catch (RuntimeException ex) {
			throw new IOException("The messages could not be read", ex);
		} finally {
			connection.disconnect();
		}
	}

	/**
	 * Trusts only the application's certificate.
	 */
	private static SSLContext trusting(Path certificate) throws IOException, GeneralSecurityException {
		KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
		store.load(null, null);
		int index = 0;
		try (InputStream input = Files.newInputStream(certificate)) {
			for (Certificate each : CertificateFactory.getInstance("X.509").generateCertificates(input)) {
				store.setCertificateEntry("application-" + index++, each);
			}
		}
		TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
		trust.init(store);
		SSLContext context = SSLContext.getInstance("TLS");
		context.init(null, trust.getTrustManagers(), null);
		return context;
	}

	/**
	 * All access is static.
	 */
	private LocalMessages() {
	}

}
