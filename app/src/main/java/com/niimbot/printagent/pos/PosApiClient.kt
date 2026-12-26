package com.niimbot.printagent.pos

import com.niimbot.printagent.util.AppLanguage
import com.niimbot.printagent.label.LabelData
import com.niimbot.printagent.label.LabelGenerator
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

sealed interface PosApiResult<out T> {
    data class Success<T>(val value: T) : PosApiResult<T>
    data object NotFound : PosApiResult<Nothing>
    data object SessionExpired : PosApiResult<Nothing>
    data class Failure(val message: String, val statusCode: Int? = null) : PosApiResult<Nothing>
}

interface PosProductGateway {
    suspend fun lookup(
        baseUrl: String,
        accessToken: String,
        normalizedSku: String
    ): PosApiResult<PosProduct>

    suspend fun create(
        baseUrl: String,
        accessToken: String,
        form: LabelData,
        operationId: String
    ): PosApiResult<PosProduct>

    suspend fun update(
        baseUrl: String,
        accessToken: String,
        form: LabelData,
        product: PosProduct
    ): PosApiResult<PosProduct>

    suspend fun addStock(
        baseUrl: String,
        accessToken: String,
        product: PosProduct,
        jumlahBarangMasuk: Int,
        hargaSatuan: Long,
        supplierId: Long?,
        operationId: String
    ): PosApiResult<PosProduct>
}

class PosApiClient(
    private val client: OkHttpClient,
    private val json: Json
) : PosProductGateway {
    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val SUPPLIER_LINK_NETWORK_ERROR get() = AppLanguage.text("Supplier barang gagal diperbarui. Periksa jaringan.", "Product suppliers could not be updated. Check the network.")
        /** Backend maximum page size for /api/stok/riwayat. */
        const val STOCK_HISTORY_LIMIT = 100
        private val VIDEO_NETWORK_ERROR get() = AppLanguage.text("Video barang gagal diperbarui. Periksa jaringan.", "Product videos could not be updated. Check the network.")
        private val VIDEO_NOT_SUPPORTED get() =
            AppLanguage.text("Server Sistem belum mendukung video barang. Perbarui backend POS terlebih dahulu.", "The System server does not support product videos yet. Update the POS backend first.")
    }

    /** Uploads of up to 50 MB over mobile data need far longer than the API's 15-second timeouts. */
    private val videoClient: OkHttpClient by lazy {
        client.newBuilder()
            .writeTimeout(3, TimeUnit.MINUTES)
            .readTimeout(2, TimeUnit.MINUTES)
            .build()
    }

    suspend fun login(baseUrl: String, username: String, password: String): PosApiResult<PosLogin> =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(apiUrl(baseUrl, "api/auth/login"))
                .header("Accept", "application/json")
                .post(json.encodeToString(PosLoginRequest(username, password)).toRequestBody(JSON_MEDIA_TYPE))
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) return@withContext failureForStatus(response.code, body)
                    runCatching { json.decodeFromString<PosLogin>(body) }
                        .fold(
                            onSuccess = { PosApiResult.Success(it) },
                            onFailure = { PosApiResult.Failure(AppLanguage.text("Respons login Lithia POS tidak valid.", "Invalid Lithia POS login response."), response.code) }
                        )
                }
            } catch (_: IOException) {
                PosApiResult.Failure(AppLanguage.text("Tidak dapat terhubung ke Lithia POS. Periksa URL dan jaringan.", "Cannot connect to Lithia POS. Check the URL and network."))
            }
        }

    suspend fun me(baseUrl: String, accessToken: String): PosApiResult<PosIdentity> =
        withContext(Dispatchers.IO) {
            val request = authenticatedRequest(baseUrl, accessToken, "api/auth/me").get().build()
            try {
                client.newCall(request).execute().use { response ->
                    if (response.code == 401) return@withContext PosApiResult.SessionExpired
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) return@withContext failureForStatus(response.code, body)
                    runCatching { json.decodeFromString<PosIdentity>(body) }
                        .fold(
                            onSuccess = { PosApiResult.Success(it) },
                            onFailure = { PosApiResult.Failure(AppLanguage.text("Respons identitas Lithia POS tidak valid.", "Invalid Lithia POS identity response."), response.code) }
                        )
                }
            } catch (_: IOException) {
                PosApiResult.Failure(AppLanguage.text("Tidak dapat terhubung ke Lithia POS. Periksa URL dan jaringan.", "Cannot connect to Lithia POS. Check the URL and network."))
            }
        }

    override suspend fun lookup(
        baseUrl: String,
        accessToken: String,
        normalizedSku: String
    ): PosApiResult<PosProduct> = withContext(Dispatchers.IO) {
        val parsedBase = PosProductRules.normalizeBaseUrl(baseUrl).toHttpUrlOrNull()
            ?: return@withContext PosApiResult.Failure(AppLanguage.text("URL Sistem tidak valid", "Invalid System URL"))
        val normalized = PosProductRules.normalizeSku(normalizedSku)
        val url = parsedBase.newBuilder()
            .addPathSegments("api/barang")
            .addQueryParameter("search", normalized)
            .addQueryParameter("page", "1")
            .addQueryParameter("limit", "100")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
            .get()
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    response.close()
                    return@withContext resolveUnauthorized(baseUrl, accessToken)
                }
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext failureForStatus(response.code, body)
                val products = runCatching { json.decodeFromString<PosProductListResponse>(body).data }
                    .recoverCatching { json.decodeFromString<PosProductSearchResponse>(body).data }
                    .getOrElse { return@withContext PosApiResult.Failure(AppLanguage.text("Respons pencarian Sistem tidak valid.", "Invalid System search response.")) }
                products.firstOrNull { PosProductRules.normalizeSku(it.sku) == normalized }
                    ?.let { PosApiResult.Success(it) }
                    ?: PosApiResult.NotFound
            }
        } catch (_: IOException) {
            PosApiResult.Failure(AppLanguage.text("Tidak dapat terhubung ke Sistem. Periksa URL dan jaringan.", "Cannot connect to the System. Check the URL and network."))
        }
    }

    suspend fun searchProducts(
        baseUrl: String,
        accessToken: String,
        query: String,
        limit: Int = 10
    ): PosApiResult<List<PosProduct>> = withContext(Dispatchers.IO) {
        val parsedBase = PosProductRules.normalizeBaseUrl(baseUrl).toHttpUrlOrNull()
            ?: return@withContext PosApiResult.Failure(AppLanguage.text("URL Sistem tidak valid", "Invalid System URL"))
        val url = parsedBase.newBuilder()
            .addPathSegments("api/barang")
            .addQueryParameter("search", query.trim())
            .addQueryParameter("page", "1")
            .addQueryParameter("limit", limit.coerceIn(1, 20).toString())
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
            .get()
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    response.close()
                    return@withContext resolveUnauthorized(baseUrl, accessToken)
                }
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext failureForStatus(response.code, body)
                runCatching { json.decodeFromString<PosProductListResponse>(body).data }
                    .recoverCatching { json.decodeFromString<PosProductSearchResponse>(body).data }
                    .fold(
                        onSuccess = { PosApiResult.Success(it) },
                        onFailure = { PosApiResult.Failure(AppLanguage.text("Respons pencarian Sistem tidak valid.", "Invalid System search response.")) }
                    )
            }
        } catch (_: IOException) {
            PosApiResult.Failure(AppLanguage.text("Tidak dapat terhubung ke Sistem. Periksa URL dan jaringan.", "Cannot connect to the System. Check the URL and network."))
        }
    }

    suspend fun listProducts(
        baseUrl: String,
        accessToken: String,
        query: String = "",
        stockStatus: String? = null,
        page: Int = 1,
        limit: Int = 50
    ): PosApiResult<PosProductListResponse> = withContext(Dispatchers.IO) {
        val parsedBase = PosProductRules.normalizeBaseUrl(baseUrl).toHttpUrlOrNull()
            ?: return@withContext PosApiResult.Failure(AppLanguage.text("URL Sistem tidak valid", "Invalid System URL"))
        val url = parsedBase.newBuilder()
            .addPathSegments("api/barang")
            .apply {
                query.trim().takeIf { it.isNotEmpty() }?.let { addQueryParameter("search", it) }
                stockStatus?.trim()?.lowercase()?.takeIf { it == "menipis" || it == "habis" }?.let {
                    addQueryParameter("stok_menipis", "true")
                }
            }
            .addQueryParameter("page", page.coerceAtLeast(1).toString())
            .addQueryParameter("limit", limit.coerceIn(1, 100).toString())
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
            .get()
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    response.close()
                    return@withContext resolveUnauthorized(baseUrl, accessToken)
                }
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext failureForStatus(response.code, body)
                runCatching { json.decodeFromString<PosProductListResponse>(body) }
                    .fold(
                        onSuccess = { PosApiResult.Success(it) },
                        onFailure = { PosApiResult.Failure(AppLanguage.text("Respons daftar barang Sistem tidak valid.", "Invalid System product list response.")) }
                    )
            }
        } catch (_: IOException) {
            PosApiResult.Failure(AppLanguage.text("Tidak dapat mengambil daftar barang. Periksa URL dan jaringan.", "Cannot load the product list. Check the URL and network."))
        }
    }

    suspend fun listActivityLogs(
        baseUrl: String,
        accessToken: String,
        page: Int = 1,
        limit: Int = 20
    ): PosApiResult<PosActivityLogListResponse> = withContext(Dispatchers.IO) {
        val safePage = page.coerceAtLeast(1)
        val safeLimit = limit.coerceIn(1, 100)
        val url = apiUrl(baseUrl, "api/logs").newBuilder()
            .addQueryParameter("limit", safeLimit.toString())
            .addQueryParameter("page", safePage.toString())
            .addQueryParameter("skip", ((safePage - 1) * safeLimit).toString())
            .addQueryParameter("sort_by", "created_at")
            .addQueryParameter("sort_order", "DESC")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
            .get()
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    response.close()
                    return@withContext resolveUnauthorized(baseUrl, accessToken)
                }
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext failureForStatus(response.code, body)
                runCatching { json.decodeFromString<PosActivityLogListResponse>(body) }
                    .fold(
                        onSuccess = { PosApiResult.Success(it) },
                        onFailure = {
                            PosApiResult.Failure(AppLanguage.text("Respons log aktivitas Sistem tidak valid.", "Invalid System activity log response."), response.code)
                        }
                    )
            }
        } catch (_: IOException) {
            PosApiResult.Failure(AppLanguage.text("Log aktivitas tidak dapat dimuat. Periksa jaringan.", "Activity log could not be loaded. Check the network."))
        }
    }

    suspend fun listSupplierOrders(
        baseUrl: String,
        accessToken: String
    ): PosApiResult<List<PosSupplierOrder>> = withContext(Dispatchers.IO) {
        val request = authenticatedRequest(baseUrl, accessToken, "api/pesanan-supplier/")
            .get()
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    response.close()
                    return@withContext resolveUnauthorized(baseUrl, accessToken)
                }
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext failureForStatus(response.code, body)
                decodeSupplierOrderList(body)?.let { PosApiResult.Success(it) }
                    ?: PosApiResult.Failure(AppLanguage.text("Respons daftar pesanan supplier tidak valid.", "Invalid supplier order list response."), response.code)
            }
        } catch (_: IOException) {
            PosApiResult.Failure(AppLanguage.text("Daftar pesanan supplier tidak dapat dimuat. Periksa jaringan.", "Supplier orders could not be loaded. Check the network."))
        }
    }

    suspend fun listPriceListSources(
        baseUrl: String,
        accessToken: String
    ): PosApiResult<List<PosPriceListSource>> = getPriceListJson(
        baseUrl,
        accessToken,
        apiUrl(baseUrl, "api/price-lists/sources")
    ) { body -> json.decodeFromString<List<PosPriceListSource>>(body) }

    /**
     * Searches the supplier price lists. A blank [query] lists everything; [sourceCode] limits the
     * result to one list. Returns [PosApiResult.NotFound] when the server has no price list API yet.
     */
    suspend fun searchPriceList(
        baseUrl: String,
        accessToken: String,
        query: String,
        sourceCode: String?,
        page: Int,
        limit: Int = PosPriceListRules.PAGE_SIZE
    ): PosApiResult<PosPriceListPage> {
        val url = apiUrl(baseUrl, "api/price-lists/items").newBuilder()
            .apply {
                PosPriceListRules.normalizeQuery(query).takeIf { it.isNotEmpty() }
                    ?.let { addQueryParameter("search", it) }
                sourceCode?.takeIf { it.isNotBlank() }?.let { addQueryParameter("source", it) }
            }
            .addQueryParameter("page", page.coerceAtLeast(1).toString())
            .addQueryParameter("limit", limit.toString())
            .build()
        return getPriceListJson(baseUrl, accessToken, url) { body -> json.decodeFromString<PosPriceListPage>(body) }
    }

    private suspend fun <T> getPriceListJson(
        baseUrl: String,
        accessToken: String,
        url: okhttp3.HttpUrl,
        decode: (String) -> T
    ): PosApiResult<T> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
            .get()
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    response.close()
                    return@withContext resolveUnauthorized(baseUrl, accessToken)
                }
                // A 404 here means the server does not have the price list endpoints yet.
                if (response.code == 404) return@withContext PosApiResult.NotFound
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext failureForStatus(response.code, body)
                runCatching { decode(body) }.fold(
                    onSuccess = { PosApiResult.Success(it) },
                    onFailure = { PosApiResult.Failure(AppLanguage.text("Respons price list dari Sistem tidak valid.", "Invalid price list response from the System."), response.code) }
                )
            }
        } catch (error: IOException) {
            android.util.Log.w("PosApiClient", "Price list request failed: ${request.url.encodedPath}", error)
            PosApiResult.Failure(AppLanguage.text("Price list tidak dapat dimuat. Periksa jaringan.", "Price list could not be loaded. Check the network."))
        }
    }

    suspend fun getSupplierOrder(
        baseUrl: String,
        accessToken: String,
        orderId: Long
    ): PosApiResult<PosSupplierOrder> = executeSupplierOrderRequest(
        baseUrl = baseUrl,
        accessToken = accessToken,
        request = authenticatedRequest(baseUrl, accessToken, "api/pesanan-supplier/$orderId")
            .get()
            .build()
    )

    suspend fun createSupplierOrder(
        baseUrl: String,
        accessToken: String,
        input: PosSupplierOrderInput
    ): PosApiResult<PosSupplierOrder> = executeSupplierOrderRequest(
        baseUrl = baseUrl,
        accessToken = accessToken,
        request = authenticatedRequest(baseUrl, accessToken, "api/pesanan-supplier/")
            .post(json.encodeToString(input).toRequestBody(JSON_MEDIA_TYPE))
            .build()
    )

    suspend fun updateSupplierOrder(
        baseUrl: String,
        accessToken: String,
        orderId: Long,
        input: PosSupplierOrderInput
    ): PosApiResult<PosSupplierOrder> = executeSupplierOrderRequest(
        baseUrl = baseUrl,
        accessToken = accessToken,
        request = authenticatedRequest(baseUrl, accessToken, "api/pesanan-supplier/$orderId")
            .put(json.encodeToString(input).toRequestBody(JSON_MEDIA_TYPE))
            .build()
    )

    suspend fun deleteSupplierOrder(
        baseUrl: String,
        accessToken: String,
        orderId: Long
    ): PosApiResult<Unit> = executeMutation(
        baseUrl = baseUrl,
        accessToken = accessToken,
        request = authenticatedRequest(baseUrl, accessToken, "api/pesanan-supplier/$orderId")
            .delete()
            .build(),
        networkError = AppLanguage.text("Pesanan supplier gagal dihapus. Periksa jaringan.", "Supplier order could not be deleted. Check the network.")
    )

    suspend fun getInventoryStatistics(
        baseUrl: String,
        accessToken: String
    ): PosApiResult<PosInventoryStatistics> = withContext(Dispatchers.IO) {
        val request = authenticatedRequest(
            baseUrl,
            accessToken,
            "api/integration/barang/statistik"
        ).get().build()
        try {
            client.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    response.close()
                    return@withContext resolveUnauthorized(baseUrl, accessToken)
                }
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext failureForStatus(response.code, body)
                runCatching { json.decodeFromString<PosInventoryStatistics>(body) }
                    .fold(
                        onSuccess = { PosApiResult.Success(it) },
                        onFailure = {
                            PosApiResult.Failure(
                                AppLanguage.text("Respons statistik barang Sistem tidak valid.", "Invalid System product statistics response."),
                                response.code
                            )
                        }
                    )
            }
        } catch (_: IOException) {
            PosApiResult.Failure(AppLanguage.text("Tidak dapat mengambil statistik barang. Periksa URL dan jaringan.", "Cannot load product statistics. Check the URL and network."))
        }
    }

    suspend fun listSuppliers(
        baseUrl: String,
        accessToken: String
    ): PosApiResult<List<PosSupplier>> = withContext(Dispatchers.IO) {
        val parsedBase = PosProductRules.normalizeBaseUrl(baseUrl).toHttpUrlOrNull()
            ?: return@withContext PosApiResult.Failure(AppLanguage.text("URL Sistem tidak valid", "Invalid System URL"))
        val request = Request.Builder()
            .url(parsedBase.newBuilder().addPathSegments("api/supplier").build())
            .header("Authorization", "Bearer ${accessToken.trim()}")
            .header("Accept", "application/json")
            .get()
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    response.close()
                    return@withContext resolveUnauthorized(baseUrl, accessToken)
                }
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext failureForStatus(response.code, body)
                val suppliers = runCatching { json.decodeFromString<List<PosSupplier>>(body) }.getOrNull()
                    ?: runCatching { json.decodeFromString<PosSupplierEnvelope>(body).data }.getOrNull()
                    ?: return@withContext PosApiResult.Failure(AppLanguage.text("Respons supplier Sistem tidak valid.", "Invalid System supplier response."))
                PosApiResult.Success(suppliers)
            }
        } catch (_: IOException) {
            PosApiResult.Failure(AppLanguage.text("Tidak dapat mengambil supplier dari Sistem. Periksa URL dan jaringan.", "Cannot load suppliers from the System. Check the URL and network."))
        }
    }

    suspend fun getProductById(
        baseUrl: String,
        accessToken: String,
        productId: Long
    ): PosApiResult<PosProduct> = executeProductRequest(
        baseUrl = baseUrl,
        accessToken = accessToken,
        request = Request.Builder()
            .url(productByIdUrl(baseUrl, productId))
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
            .get()
            .build(),
        allowNotFound = true
    )

    suspend fun uploadProductPhoto(
        baseUrl: String,
        accessToken: String,
        productId: Long,
        photo: PosPhotoUpload
    ): PosApiResult<PosProduct> = updateProductPhotos(
        baseUrl = baseUrl,
        accessToken = accessToken,
        productId = productId,
        uploads = listOf(photo)
    )

    suspend fun uploadProductPhotos(
        baseUrl: String,
        accessToken: String,
        productId: Long,
        photos: List<PosPhotoUpload>
    ): PosApiResult<PosProduct> = updateProductPhotos(
        baseUrl = baseUrl,
        accessToken = accessToken,
        productId = productId,
        uploads = photos
    )

    suspend fun updateProductPhotos(
        baseUrl: String,
        accessToken: String,
        productId: Long,
        deletePhotoIds: List<Long> = emptyList(),
        deleteLegacyPhoto: Boolean = false,
        uploads: List<PosPhotoUpload> = emptyList(),
        /** Photos replaced by one of [uploads]: removed last, so a failed upload never loses them. */
        deleteAfterUploadIds: List<Long> = emptyList()
    ): PosApiResult<PosProduct> {
        val preparedUploads = mutableListOf<Pair<PosPhotoUpload, String>>()
        uploads.forEach { photo ->
            if (!PosPhotoRules.isWithinSizeLimit(photo.bytes)) {
                return PosApiResult.Failure(AppLanguage.text("Ukuran setiap foto harus lebih dari 0 dan maksimal 10 MiB.", "Each photo must be larger than 0 and at most 10 MiB."))
            }
            val mediaType = PosPhotoRules.detectMediaType(photo.bytes)
                ?: return PosApiResult.Failure(AppLanguage.text("Format setiap foto harus berupa JPEG, PNG, atau WebP yang valid.", "Each photo must be a valid JPEG, PNG, or WebP."))
            preparedUploads += photo to mediaType
        }

        deletePhotoIds.distinct().forEach { photoId ->
            val mutation = deletePhotoById(baseUrl, accessToken, productId, photoId)
            when (mutation) {
                is PosApiResult.Success -> Unit
                PosApiResult.NotFound -> return PosApiResult.NotFound
                PosApiResult.SessionExpired -> return PosApiResult.SessionExpired
                is PosApiResult.Failure -> return mutation
            }
        }

        if (deleteLegacyPhoto) {
            val mutation = executePhotoMutation(
                baseUrl,
                accessToken,
                Request.Builder()
                    .url(integrationProductPhotoUrl(baseUrl, productId))
                    .header("Authorization", "Bearer $accessToken")
                    .header("Accept", "application/json")
                    .delete()
                    .build()
            )
            when (mutation) {
                is PosApiResult.Success -> Unit
                PosApiResult.NotFound -> return PosApiResult.NotFound
                PosApiResult.SessionExpired -> return PosApiResult.SessionExpired
                is PosApiResult.Failure -> return mutation
            }
        }

        preparedUploads.forEach { (photo, mediaType) ->
            val mutation = postProductPhoto(baseUrl, accessToken, productId, photo, mediaType)
            when (mutation) {
                is PosApiResult.Success -> Unit
                PosApiResult.NotFound -> return PosApiResult.NotFound
                PosApiResult.SessionExpired -> return PosApiResult.SessionExpired
                is PosApiResult.Failure -> return mutation
            }
        }

        deleteAfterUploadIds.distinct().forEach { photoId ->
            when (val mutation = deletePhotoById(baseUrl, accessToken, productId, photoId)) {
                // Already gone: the goal of the delete is met.
                is PosApiResult.Success, PosApiResult.NotFound -> Unit
                PosApiResult.SessionExpired -> return PosApiResult.SessionExpired
                is PosApiResult.Failure -> return mutation
            }
        }

        return getProductById(baseUrl, accessToken, productId)
    }

    /**
     * Replaces photo [photoId] with [photo]. The POS has no replace endpoint, so the new photo is
     * uploaded first, takes over the primary role if the old one had it, and only then is the old
     * photo deleted: whatever fails, the product keeps at least one good copy.
     */
    suspend fun replaceProductPhoto(
        baseUrl: String,
        accessToken: String,
        productId: Long,
        photoId: Long,
        photo: PosPhotoUpload
    ): PosApiResult<PosPhotoReplacement> {
        if (!PosPhotoRules.isWithinSizeLimit(photo.bytes)) {
            return PosApiResult.Failure(AppLanguage.text("Ukuran setiap foto harus lebih dari 0 dan maksimal 10 MiB.", "Each photo must be larger than 0 and at most 10 MiB."))
        }
        val mediaType = PosPhotoRules.detectMediaType(photo.bytes)
            ?: return PosApiResult.Failure(AppLanguage.text("Format setiap foto harus berupa JPEG, PNG, atau WebP yang valid.", "Each photo must be a valid JPEG, PNG, or WebP."))
        val before = when (val current = getProductById(baseUrl, accessToken, productId)) {
            is PosApiResult.Success -> current.value
            PosApiResult.NotFound -> return PosApiResult.NotFound
            PosApiResult.SessionExpired -> return PosApiResult.SessionExpired
            is PosApiResult.Failure -> return current
        }
        val old = before.photos.firstOrNull { it.id == photoId }
            ?: return PosApiResult.Failure(AppLanguage.text("Foto ini sudah dihapus di Sistem. Muat ulang barang.", "This photo was already deleted in the System. Reload the product."))
        when (val upload = postProductPhoto(baseUrl, accessToken, productId, photo, mediaType)) {
            is PosApiResult.Success -> Unit
            PosApiResult.NotFound -> return PosApiResult.NotFound
            PosApiResult.SessionExpired -> return PosApiResult.SessionExpired
            is PosApiResult.Failure -> return upload
        }

        // From here on the edited photo is stored; later problems are reported, not retried.
        if (old.isPrimary) {
            val after = getProductById(baseUrl, accessToken, productId)
            val newId = (after as? PosApiResult.Success)?.value?.photos
                ?.let { PosPhotoRules.uploadedPhotoIds(before.photos.mapNotNull { photo -> photo.id }.toSet(), it) }
                ?.singleOrNull()
            val primarySet = newId != null &&
                setPrimaryProductPhoto(baseUrl, accessToken, productId, newId) is PosApiResult.Success
            if (!primarySet) return PosApiResult.Success(PosPhotoReplacement(oldPhotoRemoved = false))
        }
        val removed = when (deletePhotoById(baseUrl, accessToken, productId, photoId)) {
            is PosApiResult.Success, PosApiResult.NotFound -> true
            else -> false
        }
        return PosApiResult.Success(PosPhotoReplacement(oldPhotoRemoved = removed))
    }

    private suspend fun postProductPhoto(
        baseUrl: String,
        accessToken: String,
        productId: Long,
        photo: PosPhotoUpload,
        mediaType: String
    ): PosApiResult<Unit> {
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                PosPhotoRules.normalizedFileName(photo.fileName, mediaType),
                photo.bytes.toRequestBody(mediaType.toMediaType())
            )
            .build()
        return executePhotoMutation(
            baseUrl,
            accessToken,
            Request.Builder()
                .url(productPhotosUrl(baseUrl, productId))
                .header("Authorization", "Bearer $accessToken")
                .header("Accept", "application/json")
                .post(multipart)
                .build()
        )
    }

    private suspend fun deletePhotoById(
        baseUrl: String,
        accessToken: String,
        productId: Long,
        photoId: Long
    ): PosApiResult<Unit> = executePhotoMutation(
        baseUrl,
        accessToken,
        Request.Builder()
            .url(productPhotoByIdUrl(baseUrl, productId, photoId))
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
            .delete()
            .build()
    )

    /**
     * Deletes [deleteVideoIds], uploads [uploads] in order, then reloads the product.
     * [onUploadStarted] receives the 1-based number of the video being sent and the total.
     */
    suspend fun updateProductVideos(
        baseUrl: String,
        accessToken: String,
        productId: Long,
        deleteVideoIds: List<Long> = emptyList(),
        uploads: List<PosVideoUpload> = emptyList(),
        onUploadStarted: (index: Int, total: Int) -> Unit = { _, _ -> }
    ): PosApiResult<PosProduct> {
        uploads.forEach { video ->
            if (PosVideoRules.checkSize(video.file.length()) != PosVideoRules.Check.OK) {
                return PosApiResult.Failure(AppLanguage.text("Ukuran setiap video harus lebih dari 0 dan maksimal 50 MB.", "Each video must be larger than 0 and at most 50 MB."))
            }
            if (PosVideoRules.checkDuration(video.durationMs) != PosVideoRules.Check.OK) {
                return PosApiResult.Failure(AppLanguage.text("Durasi setiap video maksimal 30 detik.", "Each video can be at most 30 seconds long."))
            }
        }

        deleteVideoIds.distinct().forEach { videoId ->
            val mutation = executeMutation(
                baseUrl,
                accessToken,
                authenticatedRequest(baseUrl, accessToken, "api/barang/$productId/videos/$videoId")
                    .delete()
                    .build(),
                VIDEO_NETWORK_ERROR
            )
            when (mutation) {
                // Already gone: the goal of the delete is met.
                is PosApiResult.Success, PosApiResult.NotFound -> Unit
                PosApiResult.SessionExpired -> return PosApiResult.SessionExpired
                is PosApiResult.Failure -> return mutation
            }
        }

        uploads.forEachIndexed { index, video ->
            onUploadStarted(index + 1, uploads.size)
            val multipart = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "file",
                    video.fileName,
                    video.file.asRequestBody(video.mediaType.toMediaType())
                )
                .addFormDataPart(
                    "durasi_detik",
                    "%.2f".format(java.util.Locale.US, video.durationMs / 1000.0)
                )
                .apply {
                    video.thumbnailJpeg?.let { thumbnail ->
                        addFormDataPart(
                            "thumbnail",
                            "thumbnail.jpg",
                            thumbnail.toRequestBody("image/jpeg".toMediaType())
                        )
                    }
                }
                .build()
            val mutation = executeMutation(
                baseUrl,
                accessToken,
                authenticatedRequest(baseUrl, accessToken, "api/barang/$productId/videos")
                    .post(multipart)
                    .build(),
                VIDEO_NETWORK_ERROR,
                httpClient = videoClient
            )
            when (mutation) {
                is PosApiResult.Success -> Unit
                PosApiResult.NotFound -> return PosApiResult.Failure(VIDEO_NOT_SUPPORTED)
                PosApiResult.SessionExpired -> return PosApiResult.SessionExpired
                is PosApiResult.Failure -> return mutation
            }
        }

        return getProductById(baseUrl, accessToken, productId)
    }

    /** Marks an existing photo as the product's primary photo, then reloads the product. */
    suspend fun setPrimaryProductPhoto(
        baseUrl: String,
        accessToken: String,
        productId: Long,
        photoId: Long
    ): PosApiResult<PosProduct> {
        val mutation = executePhotoMutation(
            baseUrl,
            accessToken,
            Request.Builder()
                .url(productPhotoPrimaryUrl(baseUrl, productId, photoId))
                .header("Authorization", "Bearer $accessToken")
                .header("Accept", "application/json")
                .put(ByteArray(0).toRequestBody(null))
                .build()
        )
        return mutation.thenReloadProduct(baseUrl, accessToken, productId)
    }

    /** Links [supplierId] to the product without a stock-in, then reloads the product. */
    suspend fun linkProductSupplier(
        baseUrl: String,
        accessToken: String,
        productId: Long,
        supplierId: Long
    ): PosApiResult<PosProduct> {
        val body = json.encodeToString(PosProductSupplierLinkRequest(supplierId))
        val mutation = executeMutation(
            baseUrl,
            accessToken,
            authenticatedRequest(baseUrl, accessToken, "api/barang/$productId/suppliers")
                .post(body.toRequestBody(JSON_MEDIA_TYPE))
                .build(),
            SUPPLIER_LINK_NETWORK_ERROR
        )
        return mutation.thenReloadProduct(baseUrl, accessToken, productId)
    }

    /** Unlinks [supplierId] from the product (stock history is kept), then reloads the product. */
    suspend fun unlinkProductSupplier(
        baseUrl: String,
        accessToken: String,
        productId: Long,
        supplierId: Long
    ): PosApiResult<PosProduct> {
        val mutation = executeMutation(
            baseUrl,
            accessToken,
            authenticatedRequest(baseUrl, accessToken, "api/barang/$productId/suppliers/$supplierId")
                .delete()
                .build(),
            SUPPLIER_LINK_NETWORK_ERROR
        )
        return mutation.thenReloadProduct(baseUrl, accessToken, productId)
    }

    /** Stock-in history of one product, newest first, optionally limited to one supplier. */
    suspend fun listProductStockInHistory(
        baseUrl: String,
        accessToken: String,
        productId: Long,
        supplierId: Long? = null,
        limit: Int = STOCK_HISTORY_LIMIT
    ): PosApiResult<PosStockHistoryPage> = withContext(Dispatchers.IO) {
        val url = PosProductRules.normalizeBaseUrl(baseUrl).toHttpUrlOrNull()
            ?.newBuilder()
            ?.addPathSegments("api/stok/riwayat")
            ?.addQueryParameter("barang_id", productId.toString())
            ?.apply { supplierId?.let { addQueryParameter("supplier_id", it.toString()) } }
            ?.addQueryParameter("jenis", "masuk")
            ?.addQueryParameter("limit", limit.coerceIn(1, STOCK_HISTORY_LIMIT).toString())
            ?.build()
            ?: return@withContext PosApiResult.Failure(AppLanguage.text("URL Sistem tidak valid", "Invalid System URL"))
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
            .get()
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    response.close()
                    return@withContext resolveUnauthorized(baseUrl, accessToken)
                }
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext failureForStatus(response.code, body)
                val page = runCatching { json.decodeFromString<PosStockHistoryPage>(body) }.getOrNull()
                    ?: return@withContext PosApiResult.Failure(AppLanguage.text("Respons riwayat stok Sistem tidak valid.", "Invalid System stock history response."), response.code)
                // Defensive: keep only stock-in rows of the requested supplier even if a filter is ignored.
                PosApiResult.Success(page.copy(data = page.data.filter { entry ->
                    entry.jenis.equals("masuk", ignoreCase = true) &&
                        (supplierId == null || entry.supplierId == supplierId)
                }))
            }
        } catch (_: IOException) {
            PosApiResult.Failure(AppLanguage.text("Riwayat harga tidak dapat dimuat. Periksa jaringan.", "Price history could not be loaded. Check the network."))
        }
    }

    suspend fun deleteProductPhoto(
        baseUrl: String,
        accessToken: String,
        productId: Long
    ): PosApiResult<PosProduct> {
        val mutation = executePhotoMutation(
            baseUrl,
            accessToken,
            Request.Builder()
                .url(integrationProductPhotoUrl(baseUrl, productId))
                .header("Authorization", "Bearer $accessToken")
                .header("Accept", "application/json")
                .delete()
                .build()
        )
        return mutation.thenReloadProduct(baseUrl, accessToken, productId)
    }

    suspend fun downloadProductPhoto(
        baseUrl: String,
        fotoUrl: String?
    ): PosApiResult<ByteArray> = withContext(Dispatchers.IO) {
        val finalUrl = PosProductRules.resolvePhotoUrl(baseUrl, fotoUrl)?.toHttpUrlOrNull()
            ?: return@withContext PosApiResult.NotFound
        val call = client.newCall(Request.Builder().url(finalUrl).get().build())
        // A blocking OkHttp call ignores coroutine cancellation; abort the transfer when the
        // caller stops waiting (for example a list row scrolled off screen).
        val cancelOnAbandon = launch {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        try {
            call.execute().use { response ->
                if (response.code == 404) return@withContext PosApiResult.NotFound
                if (!response.isSuccessful) {
                    return@withContext PosApiResult.Failure(
                        AppLanguage.text("Foto barang gagal dimuat (HTTP ${response.code}).", "Product photo could not be loaded (HTTP ${response.code})."),
                        response.code
                    )
                }
                val body = response.body ?: return@withContext PosApiResult.NotFound
                if (body.contentLength() > PosPhotoRules.MAX_BYTES) {
                    return@withContext PosApiResult.Failure(AppLanguage.text("Ukuran foto barang melebihi 10 MiB.", "Product photo is larger than 10 MiB."))
                }
                val bytes = body.bytes()
                if (bytes.size > PosPhotoRules.MAX_BYTES) {
                    return@withContext PosApiResult.Failure(AppLanguage.text("Ukuran foto barang melebihi 10 MiB.", "Product photo is larger than 10 MiB."))
                }
                PosApiResult.Success(bytes)
            }
        } catch (_: IOException) {
            PosApiResult.Failure(AppLanguage.text("Foto barang tidak dapat dimuat. Periksa jaringan.", "Product photo could not be loaded. Check the network."))
        } finally {
            cancelOnAbandon.cancel()
        }
    }

    suspend fun getProductMeta(
        baseUrl: String,
        accessToken: String
    ): PosApiResult<PosProductMeta> = when (val result = listSuppliers(baseUrl, accessToken)) {
        is PosApiResult.Success -> PosApiResult.Success(
            PosProductMeta(suppliers = result.value, satuan = listOf("pcs"))
        )
        PosApiResult.NotFound -> PosApiResult.Success(PosProductMeta(satuan = listOf("pcs")))
        PosApiResult.SessionExpired -> PosApiResult.SessionExpired
        is PosApiResult.Failure -> result
    }

    suspend fun subtractStock(
        baseUrl: String,
        accessToken: String,
        product: PosProduct,
        quantity: Int,
        unitPrice: Long,
        operationId: String
    ): PosApiResult<PosProduct> {
        if (quantity > product.stok) {
            return PosApiResult.Failure(AppLanguage.text("Jumlah stok keluar melebihi stok yang tersedia.", "Stock-out quantity is more than the available stock."))
        }
        val productId = product.id
            ?: return PosApiResult.Failure(AppLanguage.text("ID barang Sistem tidak tersedia. Muat ulang data barang.", "System product ID is not available. Reload the product data."))
        val stock = PosStockAdjustmentRequest(
            barangId = productId,
            jumlah = quantity,
            hargaSatuan = unitPrice,
            keterangan = "Lithia Label Printer | OPERATION_ID=$operationId"
        )
        return executeStockMutation(
            baseUrl = baseUrl,
            accessToken = accessToken,
            request = authenticatedRequest(baseUrl, accessToken, "api/stok/keluar")
                .post(json.encodeToString(stock).toRequestBody(JSON_MEDIA_TYPE))
                .build(),
            updatedProduct = product.copy(stok = product.stok - quantity)
        )
    }

    suspend fun updateProductById(
        baseUrl: String,
        accessToken: String,
        productId: Long,
        input: PosProductEditInput
    ): PosApiResult<PosProduct> {
        val requestBody = PosProductUpdateByIdRequest(
            sku = input.sku,
            nama = input.nama,
            merek = input.merek,
            supplierId = input.supplierId,
            hargaModal = input.hargaBeli,
            hargaBeliKode = input.hargaBeliKode,
            hargaJual = input.hargaJual,
            stokMinimum = input.stokMinimum,
            satuan = input.satuan,
            deskripsi = input.deskripsi
        )
        val mutation = executeMutation(
            baseUrl = baseUrl,
            accessToken = accessToken,
            request = Request.Builder()
                .url(productByIdUrl(baseUrl, productId))
                .header("Authorization", "Bearer $accessToken")
                .header("Accept", "application/json")
                .put(json.encodeToString(requestBody).toRequestBody(JSON_MEDIA_TYPE))
                .build(),
            networkError = AppLanguage.text("Informasi barang gagal diperbarui. Periksa jaringan.", "Product information could not be updated. Check the network.")
        )
        return mutation.thenReloadProduct(baseUrl, accessToken, productId)
    }

    suspend fun deleteProductById(
        baseUrl: String,
        accessToken: String,
        productId: Long
    ): PosApiResult<Unit> = executeMutation(
        baseUrl = baseUrl,
        accessToken = accessToken,
        request = Request.Builder()
            .url(productByIdUrl(baseUrl, productId))
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
            .delete()
            .build(),
        networkError = AppLanguage.text("Barang gagal dihapus. Periksa jaringan.", "Product could not be deleted. Check the network.")
    )

    suspend fun createProduct(
        baseUrl: String,
        accessToken: String,
        input: PosProductCreateInput
    ): PosApiResult<PosProduct> {
        val requestBody = PosProductCreateRequest(
            sku = input.sku?.trim()?.takeIf { it.isNotEmpty() },
            nama = input.nama,
            merek = input.merek,
            supplierId = input.supplierId,
            hargaModal = input.hargaBeli,
            hargaBeliKode = input.hargaBeliKode,
            hargaJual = input.hargaJual,
            stokMinimum = input.stokMinimum,
            satuan = input.satuan,
            deskripsi = input.deskripsi,
            foto = null,
            stokAwal = input.stokAwal
        )
        return executeProductRequest(
            baseUrl = baseUrl,
            accessToken = accessToken,
            request = authenticatedRequest(baseUrl, accessToken, "api/barang")
                .post(json.encodeToString(requestBody).toRequestBody(JSON_MEDIA_TYPE))
                .build()
        )
    }

    @Suppress("UNUSED_PARAMETER")
    override suspend fun create(
        baseUrl: String,
        accessToken: String,
        form: LabelData,
        operationId: String
    ): PosApiResult<PosProduct> {
        val supplierId = form.supplierId
            ?: return PosApiResult.Failure(AppLanguage.text("Supplier Sistem belum dipilih.", "No System supplier selected yet."))
        val product = PosProductCreateRequest(
            sku = form.sku,
            nama = form.nama,
            merek = "",
            supplierId = supplierId,
            hargaModal = form.hargaBeli,
            hargaBeliKode = form.kodeHargaBeli ?: LabelGenerator.encodePurchasePrice(form.hargaBeli),
            hargaJual = form.hargaJual,
            stokMinimum = 5,
            satuan = "pcs",
            deskripsi = "",
            foto = "",
            stokAwal = form.jumlahBarangMasuk
        )
        return executeProductRequest(
            baseUrl = baseUrl,
            accessToken = accessToken,
            request = authenticatedRequest(baseUrl, accessToken, "api/barang")
                .post(json.encodeToString(product).toRequestBody(JSON_MEDIA_TYPE))
                .build()
        )
    }

    override suspend fun update(
        baseUrl: String,
        accessToken: String,
        form: LabelData,
        product: PosProduct
    ): PosApiResult<PosProduct> {
        val productId = product.id
            ?: return PosApiResult.Failure(AppLanguage.text("ID barang Sistem tidak tersedia. Muat ulang data barang.", "System product ID is not available. Reload the product data."))
        val requestBody = PosProductUpdateRequest(
            nama = form.nama,
            hargaModal = form.hargaBeli,
            hargaJual = form.hargaJual
        )
        return executeProductRequest(
            baseUrl = baseUrl,
            accessToken = accessToken,
            request = authenticatedRequest(baseUrl, accessToken, "api/barang/$productId")
                .put(json.encodeToString(requestBody).toRequestBody(JSON_MEDIA_TYPE))
                .build()
        )
    }

    override suspend fun addStock(
        baseUrl: String,
        accessToken: String,
        product: PosProduct,
        jumlahBarangMasuk: Int,
        hargaSatuan: Long,
        supplierId: Long?,
        operationId: String
    ): PosApiResult<PosProduct> {
        val productId = product.id
            ?: return PosApiResult.Failure(AppLanguage.text("ID barang Sistem tidak tersedia. Muat ulang data barang.", "System product ID is not available. Reload the product data."))
        val stock = PosStockAdjustmentRequest(
            barangId = productId,
            jumlah = jumlahBarangMasuk,
            hargaSatuan = hargaSatuan,
            keterangan = "Lithia Label Printer | OPERATION_ID=$operationId",
            supplierId = supplierId
        )
        return executeStockMutation(
            baseUrl = baseUrl,
            accessToken = accessToken,
            request = authenticatedRequest(baseUrl, accessToken, "api/stok/masuk")
                .post(json.encodeToString(stock).toRequestBody(JSON_MEDIA_TYPE))
                .build(),
            updatedProduct = product.copy(stok = product.stok + jumlahBarangMasuk)
        )
    }

    suspend fun testConnection(baseUrl: String, accessToken: String): PosApiResult<PosIdentity> =
        me(baseUrl, accessToken)

    private suspend fun executeProductRequest(
        baseUrl: String,
        accessToken: String,
        request: Request,
        allowNotFound: Boolean = false
    ): PosApiResult<PosProduct> = withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute().use { response ->
                if (allowNotFound && response.code == 404) return@withContext PosApiResult.NotFound
                if (response.code == 401) {
                    response.close()
                    return@withContext resolveUnauthorized(baseUrl, accessToken)
                }
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext failureForStatus(response.code, body)
                decodeProduct(body)?.let { PosApiResult.Success(it) }
                        ?: PosApiResult.Failure(AppLanguage.text("Respons Sistem tidak valid.", "Invalid System response."), response.code)
            }
        } catch (_: IOException) {
            PosApiResult.Failure(AppLanguage.text("Tidak dapat terhubung ke Sistem. Periksa URL dan jaringan.", "Cannot connect to the System. Check the URL and network."))
        }
    }

    private suspend fun executeSupplierOrderRequest(
        baseUrl: String,
        accessToken: String,
        request: Request
    ): PosApiResult<PosSupplierOrder> = withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    response.close()
                    return@withContext resolveUnauthorized(baseUrl, accessToken)
                }
                if (response.code == 404) return@withContext PosApiResult.NotFound
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext failureForStatus(response.code, body)
                decodeSupplierOrder(body)?.let { PosApiResult.Success(it) }
                    ?: PosApiResult.Failure(AppLanguage.text("Respons pesanan supplier tidak valid.", "Invalid supplier order response."), response.code)
            }
        } catch (_: IOException) {
            PosApiResult.Failure(AppLanguage.text("Pesanan supplier gagal disimpan. Periksa jaringan.", "Supplier order could not be saved. Check the network."))
        }
    }

    private suspend fun executePhotoMutation(
        baseUrl: String,
        accessToken: String,
        request: Request
    ): PosApiResult<Unit> = executeMutation(
        baseUrl,
        accessToken,
        request,
        AppLanguage.text("Foto barang gagal diperbarui. Periksa jaringan.", "Product photos could not be updated. Check the network.")
    )

    private suspend fun executeStockMutation(
        baseUrl: String,
        accessToken: String,
        request: Request,
        updatedProduct: PosProduct
    ): PosApiResult<PosProduct> = when (
        val result = executeMutation(
            baseUrl,
            accessToken,
            request,
            AppLanguage.text("Stok barang gagal diperbarui. Periksa jaringan.", "Product stock could not be updated. Check the network.")
        )
    ) {
        is PosApiResult.Success -> PosApiResult.Success(updatedProduct)
        PosApiResult.NotFound -> PosApiResult.NotFound
        PosApiResult.SessionExpired -> PosApiResult.SessionExpired
        is PosApiResult.Failure -> result
    }

    private suspend fun executeMutation(
        baseUrl: String,
        accessToken: String,
        request: Request,
        networkError: String,
        httpClient: OkHttpClient = client
    ): PosApiResult<Unit> = withContext(Dispatchers.IO) {
        try {
            httpClient.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    response.close()
                    return@withContext resolveUnauthorized(baseUrl, accessToken)
                }
                if (response.code == 404) return@withContext PosApiResult.NotFound
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext failureForStatus(response.code, body)
                PosApiResult.Success(Unit)
            }
        } catch (_: IOException) {
            PosApiResult.Failure(networkError)
        }
    }

    private suspend fun PosApiResult<Unit>.thenReloadProduct(
        baseUrl: String,
        accessToken: String,
        productId: Long
    ): PosApiResult<PosProduct> = when (this) {
        is PosApiResult.Success -> getProductById(baseUrl, accessToken, productId)
        PosApiResult.NotFound -> PosApiResult.NotFound
        PosApiResult.SessionExpired -> PosApiResult.SessionExpired
        is PosApiResult.Failure -> this
    }

    private fun authenticatedRequest(
        baseUrl: String,
        accessToken: String,
        path: String
    ): Request.Builder = Request.Builder()
        .url(apiUrl(baseUrl, path))
        .header("Authorization", "Bearer $accessToken")
        .header("Accept", "application/json")

    private fun apiUrl(baseUrl: String, path: String) =
        PosProductRules.normalizeBaseUrl(baseUrl).toHttpUrlOrNull()
            ?.newBuilder()
            ?.addPathSegments(path)
            ?.build()
            ?: throw IllegalArgumentException(AppLanguage.text("URL Lithia POS tidak valid", "Invalid Lithia POS URL"))

    private fun productByIdUrl(baseUrl: String, productId: Long): okhttp3.HttpUrl {
        val parsedBase = PosProductRules.normalizeBaseUrl(baseUrl).toHttpUrlOrNull()
            ?: throw IllegalArgumentException(AppLanguage.text("URL Sistem tidak valid", "Invalid System URL"))
        return parsedBase.newBuilder()
            .addPathSegments("api/barang")
            .addPathSegment(productId.toString())
            .build()
    }

    private fun integrationProductPhotoUrl(baseUrl: String, productId: Long): okhttp3.HttpUrl =
        apiUrl(baseUrl, "api/integration/barang/$productId/foto")

    private fun productPhotosUrl(baseUrl: String, productId: Long): okhttp3.HttpUrl =
        apiUrl(baseUrl, "api/barang/$productId/photos")

    private fun productPhotoByIdUrl(baseUrl: String, productId: Long, photoId: Long): okhttp3.HttpUrl =
        apiUrl(baseUrl, "api/barang/$productId/photos/$photoId")

    private fun productPhotoPrimaryUrl(baseUrl: String, productId: Long, photoId: Long): okhttp3.HttpUrl =
        apiUrl(baseUrl, "api/barang/$productId/photos/$photoId/primary")

    private fun decodeProduct(body: String): PosProduct? =
        runCatching { json.decodeFromString<PosProduct>(body) }.getOrNull()
            ?: runCatching { json.decodeFromString<PosProductEnvelope>(body).data }.getOrNull()

    private fun decodeSupplierOrder(body: String): PosSupplierOrder? =
        runCatching { json.decodeFromString<PosSupplierOrder>(body) }.getOrNull()
            ?: runCatching { json.decodeFromString<PosSupplierOrderEnvelope>(body).data }.getOrNull()

    private fun decodeSupplierOrderList(body: String): List<PosSupplierOrder>? =
        runCatching { json.decodeFromString<List<PosSupplierOrder>>(body) }.getOrNull()
            ?: runCatching { json.decodeFromString<PosSupplierOrderListEnvelope>(body).data }.getOrNull()
            ?: runCatching { json.decodeFromString<PosSupplierOrderItemsEnvelope>(body).items }.getOrNull()

    private fun resolveUnauthorized(baseUrl: String, accessToken: String): PosApiResult<Nothing> {
        val request = authenticatedRequest(baseUrl, accessToken, "api/auth/me").get().build()
        return try {
            client.newCall(request).execute().use { response ->
                when {
                    response.code == 401 -> PosApiResult.SessionExpired
                    response.isSuccessful -> PosApiResult.Failure(
                        AppLanguage.text("Sesi masih aktif, tetapi akun tidak diizinkan mengakses fitur ini.", "The session is active, but this account is not allowed to use this feature."),
                        401
                    )
                    else -> PosApiResult.Failure(
                        AppLanguage.text("Tidak dapat memverifikasi sesi Lithia POS (HTTP ${response.code}).", "Cannot verify the Lithia POS session (HTTP ${response.code})."),
                        response.code
                    )
                }
            }
        } catch (_: IOException) {
            PosApiResult.Failure(AppLanguage.text("Tidak dapat memverifikasi sesi Lithia POS. Periksa jaringan.", "Cannot verify the Lithia POS session. Check the network."))
        }
    }

    private fun failureForStatus(code: Int, responseBody: String = ""): PosApiResult.Failure {
        val detail = extractApiDetail(responseBody)
        return when (code) {
            401 -> PosApiResult.Failure(AppLanguage.text("Username atau password Lithia POS salah.", "Wrong Lithia POS username or password."), code)
            403 -> PosApiResult.Failure(AppLanguage.text("Akses Lithia POS ditolak.", "Lithia POS access denied."), code)
            422 -> PosApiResult.Failure(
                    detail?.let { AppLanguage.text("Data ditolak Sistem: $it", "Data rejected by the System: $it") }
                        ?: AppLanguage.text("Data ditolak Sistem karena ada isian yang tidak valid.", "Data rejected by the System because some fields are invalid."),
                code
            )
            else -> PosApiResult.Failure(
                    detail?.let { AppLanguage.text("Sistem gagal memproses permintaan (HTTP $code): $it", "The System could not process the request (HTTP $code): $it") }
                        ?: AppLanguage.text("Sistem gagal memproses permintaan (HTTP $code).", "The System could not process the request (HTTP $code)."),
                code
            )
        }
    }

    private fun extractApiDetail(responseBody: String): String? {
        if (responseBody.isBlank()) return null
        val detail = runCatching {
            (json.parseToJsonElement(responseBody) as? JsonObject)?.get("detail")
        }.getOrNull() ?: return null
        return when (detail) {
            is JsonPrimitive -> detail.content
            is JsonArray -> detail.joinToString("; ") { item ->
                val objectItem = item as? JsonObject
                val location = (objectItem?.get("loc") as? JsonArray)
                    ?.joinToString(".") { (it as? JsonPrimitive)?.content.orEmpty() }
                val message = (objectItem?.get("msg") as? JsonPrimitive)?.content
                listOfNotNull(location?.takeIf { it.isNotBlank() }, message).joinToString(": ")
                    .ifBlank { item.toString() }
            }
            else -> detail.toString()
        }.take(500)
    }
}
