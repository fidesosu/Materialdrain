package tools.senko.materialdrain.provider.pixeldrain.internal


// --- Generic API Response Wrapper ---
sealed class PixeldrainResult<T> {
    data class Success<T>(val data: T) : PixeldrainResult<T>()
    data class Error<T>(val errorDetails: FileUploadResponse) : PixeldrainResult<T>() // Consistent error type
}
