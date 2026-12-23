package com.orbelhq.orbel.idempotency

import com.orbelhq.orbel.database.Dialect

/** The statements that create the table `idempotency_keys`, for the migration of a project. */
public fun keysTable(dialect: Dialect): String =
    """
    CREATE TABLE idempotency_keys (
      id VARCHAR(64) PRIMARY KEY,
      fingerprint VARCHAR(64) NOT NULL,
      owner VARCHAR(32) NOT NULL,
      response ${dialect.longTextType()} NOT NULL,
      expires_at BIGINT NOT NULL
    );
    CREATE INDEX idempotency_keys_expires_at ON idempotency_keys (expires_at);

    """.trimIndent()
