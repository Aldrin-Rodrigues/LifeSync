package com.lifesync.data

/** Projection for joining extracted rows back to their parent entry on export. */
data class IdempotencyKey(val id: Long, val idempotencyKey: String)
