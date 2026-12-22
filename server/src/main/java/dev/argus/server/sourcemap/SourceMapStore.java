package dev.argus.server.sourcemap;

import dev.argus.server.common.Sha256;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

@Repository
public class SourceMapStore {

	/** Older releases are removed, because maps are large and old versions of a site stop being used. */
	static final int KEPT_RELEASES = 10;

	private static final SecureRandom RANDOM = new SecureRandom();

	public record Release(String release, long files, long bytes, Instant uploadedAt) {
	}

	record Entry(long id, String file, Instant uploadedAt) {
	}

	static class ProjectFullException extends RuntimeException {
	}

	private final JdbcClient jdbc;
	private final long maxProjectBytes;

	public SourceMapStore(JdbcClient jdbc,
			@Value("${argus.limits.sourcemap-megabytes-per-project:200}") long maxProjectMegabytes) {
		this.jdbc = jdbc;
		this.maxProjectBytes = maxProjectMegabytes * 1024 * 1024;
	}

	/** Replaces the project's upload key. The caller has to show it now: only the hash is kept. */
	public String newUploadKey(long projectId) {
		byte[] secret = new byte[24];
		RANDOM.nextBytes(secret);
		// The prefix makes a leaked key easy to recognise, for people and for secret scanners.
		String key = "argus_upload_" + HexFormat.of().formatHex(secret);
		jdbc.sql("UPDATE projects SET upload_key_hash = :hash WHERE id = :id")
				.param("hash", Sha256.hex(key)).param("id", projectId).update();
		return key;
	}

	public boolean isUploadKey(long projectId, String key) {
		return key != null && jdbc.sql("SELECT upload_key_hash FROM projects WHERE id = :id AND upload_key_hash IS NOT NULL")
				.param("id", projectId).query(String.class).optional()
				.filter(hash -> MessageDigest.isEqual(hash.getBytes(StandardCharsets.US_ASCII),
						Sha256.hex(key).getBytes(StandardCharsets.US_ASCII)))
				.isPresent();
	}

	/** Building the same release again replaces its maps. */
	@Transactional
	public void save(long projectId, String release, String file, byte[] map) {
		jdbc.sql("""
				INSERT INTO source_maps (project_id, release, file, content)
				VALUES (:projectId, :release, :file, :content)
				ON CONFLICT (project_id, release, file)
				DO UPDATE SET content = EXCLUDED.content, uploaded_at = now()
				""")
				.param("projectId", projectId).param("release", release).param("file", file)
				.param("content", gzip(map))
				.update();
		jdbc.sql("""
				DELETE FROM source_maps WHERE project_id = :projectId AND release NOT IN (
				    SELECT release FROM source_maps WHERE project_id = :projectId
				    GROUP BY release ORDER BY max(uploaded_at) DESC, max(id) DESC LIMIT :kept)
				""")
				.param("projectId", projectId).param("kept", KEPT_RELEASES)
				.update();
		long total = jdbc.sql("SELECT coalesce(sum(octet_length(content)), 0) FROM source_maps WHERE project_id = :id")
				.param("id", projectId).query(Long.class).single();
		if (total > maxProjectBytes) {
			throw new ProjectFullException(); // rolls this upload back
		}
	}

	/** Most recently uploaded first. {@code bytes} is what they take up here, compressed. */
	public List<Release> releases(long projectId) {
		return jdbc.sql("""
				SELECT release, count(*) AS files, sum(octet_length(content)) AS bytes, max(uploaded_at) AS uploaded_at
				FROM source_maps WHERE project_id = :projectId
				GROUP BY release ORDER BY max(uploaded_at) DESC, max(id) DESC
				""")
				.param("projectId", projectId)
				.query((rs, row) -> new Release(rs.getString("release"), rs.getLong("files"), rs.getLong("bytes"),
						rs.getTimestamp("uploaded_at").toInstant()))
				.list();
	}

	List<Entry> find(long projectId, String release, Collection<String> files) {
		return jdbc.sql("""
				SELECT id, file, uploaded_at FROM source_maps
				WHERE project_id = :projectId AND release = :release AND file IN (:files)
				""")
				.param("projectId", projectId).param("release", release).param("files", files)
				.query((rs, row) -> new Entry(rs.getLong("id"), rs.getString("file"),
						rs.getTimestamp("uploaded_at").toInstant()))
				.list();
	}

	/** Empty when the map was removed in the meantime. */
	Optional<byte[]> content(long id) {
		return jdbc.sql("SELECT content FROM source_maps WHERE id = :id")
				.param("id", id).query(byte[].class).optional()
				.map(SourceMapStore::gunzip);
	}

	private static byte[] gunzip(byte[] content) {
		try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(content))) {
			return gzip.readAllBytes();
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static byte[] gzip(byte[] content) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
			gzip.write(content);
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		return out.toByteArray();
	}
}
