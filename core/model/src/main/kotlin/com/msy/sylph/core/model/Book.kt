package com.msy.sylph.core.model

import java.io.Closeable

/**
 * A book the reader and listening open: an EPUB file, or a novel from an online source whose
 * chapters are fetched as they are needed. Close it when done.
 */
interface Book : Closeable {
    val entry: Entry
    val installments: List<Installment>

    suspend fun content(installment: Installment): Result<InstallmentContent.Text>

    /**
     * The installment's content if it can be had without the network, for going through the
     * whole book (search); null otherwise.
     */
    suspend fun contentOffline(installment: Installment): InstallmentContent.Text? = content(installment).getOrNull()
}
