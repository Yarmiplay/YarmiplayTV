package com.yarmiplaytv.media

/** What a library screen should say when a server's libraries fail to load. */
data class LibraryLoadFailure(val message: String, val needsSignIn: Boolean)

fun libraryLoadFailure(error: Throwable): LibraryLoadFailure {
    val code = (error as? MediaSourceException)?.httpCode
    val needsSignIn = code == 401 || code == 403
    val message = if (needsSignIn) {
        "Session expired. Sign in again."
    } else {
        "Couldn't load libraries: ${error.message ?: "Couldn't load libraries"}"
    }
    return LibraryLoadFailure(message, needsSignIn)
}
