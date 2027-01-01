package com.shanoye.voice

import com.example.carshared.ResourceTransfer
import java.io.File
import java.io.InputStream

internal object VerifiedModelCopy {
    fun copy(input: InputStream, file: File, release: SpeechModelRelease, offset: Long = 0L,
             check: () -> Unit = {}, progress: (ResourceTransfer.Progress) -> Unit) =
        ResourceTransfer.copy(input, file, offset, release.size, release.sha256, check, progress)
}
