package dev.argus.server.project;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "projects")
public class Project {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false)
	private String name;

	/** Identifies the project to the SDK. Ships inside client code, so it is not a secret. */
	@Column(name = "public_key", nullable = false, unique = true)
	private String publicKey;

	/** Who can see the project. Has no getter, so it stays out of API responses. */
	@Column(name = "owner_id", updatable = false)
	private Long ownerId;

	/** Read only here; SourceMapStore changes it. No getter for the hash itself. */
	@Column(name = "upload_key_hash", insertable = false, updatable = false)
	private String uploadKeyHash;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt = Instant.now();

	protected Project() {
	}

	public Project(long ownerId, String name, String publicKey) {
		this.ownerId = ownerId;
		this.name = name;
		this.publicKey = publicKey;
	}

	public Long getId() {
		return id;
	}

	public String getName() {
		return name;
	}

	public void setName(String name) {
		this.name = name;
	}

	public String getPublicKey() {
		return publicKey;
	}

	public boolean isUploadKeySet() {
		return uploadKeyHash != null;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}
}
