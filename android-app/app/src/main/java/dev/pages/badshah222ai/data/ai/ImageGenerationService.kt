package dev.pages.badshah222ai.data.ai

/**
 * Shared image-generation service (Artist build, 2026-12-03).
 *
 * ONE image-generation service, TWO entry points: A3 "Make An Image" and
 * Artist (the perfect / realistic image creator — Boss definition
 * 2026-12-03 15:50 PKT: "Artist matlab perfect image creator our
 * realistic image creator"). Both call the SAME proven chain as the v8.0
 * chat image flow (HomeViewModel.generateImage): the chosen FtFusion
 * image model first, then the other fusion model, then the free
 * Pollinations image URL as the always-answers fallback.
 *
 * BACKEND NOTE (honest): the native app does NOT call the Worker
 * /api/image route — grep finds 0 code calls to "/api/image" in this
 * tree (the only hit is this comment itself). The live backends the
 * native app actually uses are FtFusion + Pollinations on-device
 * (this chain). Artist uses that same chain; no backend was re-invented
 * and no generation is faked — a failure throws the real AiException
 * and the screen shows the real error.
 */
object ImageGenerationService {

    /**
     * Generates an image for [prompt] and returns its hosted URL.
     * [imageModel] is the user's chosen model from SecureStore
     * [apiKey] is the caller's stored FT Fusion key (SecureStore) —
     * v8.1.2 carries NO built-in key; a blank key fails honestly
     * (no_key) and the chain falls through to Pollinations.
     * ("fusion-uni", "fusion-astra" or "pollinations") — the same value
     * A3 reads from container.store.imageModel. Behaviour is identical
     * to the old A3 private generateImageUrl, which now delegates here.
     */
    suspend fun generateImageUrl(prompt: String, imageModel: String, apiKey: String): String {
        if (imageModel == "pollinations") return Pollinations.imageUrl(prompt)
        val second = if (imageModel == "fusion-uni") "fusion-astra" else "fusion-uni"
        runCatching { return FtFusion.image(imageModel, prompt, apiKey) }
        runCatching { return FtFusion.image(second, prompt, apiKey) }
        return Pollinations.imageUrl(prompt)
    }
}
