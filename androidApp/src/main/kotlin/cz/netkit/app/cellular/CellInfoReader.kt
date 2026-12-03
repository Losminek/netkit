package cz.netkit.app.cellular

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.CellIdentityNr
import android.telephony.CellInfo
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoTdscdma
import android.telephony.CellInfoWcdma
import android.telephony.CellSignalStrengthNr
import android.telephony.TelephonyManager
import cz.netkit.shared.cellular.CELL_UNAVAILABLE
import cz.netkit.shared.cellular.CellInfoReading
import cz.netkit.shared.cellular.CellRat
import cz.netkit.shared.cellular.CellStrengthReading
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** Outcome of one `requestCellInfoUpdate` of one SIM. */
internal sealed interface CellInfoResult {
    data class Cells(
        val readings: List<CellInfoReading>,
        val signalReadings: List<CellStrengthReading> = emptyList(),
    ) : CellInfoResult
    /** Modem error, timeout, binder failure or a missing telephony feature. */
    data object Failed : CellInfoResult
    /** ACCESS_FINE_LOCATION or READ_PHONE_STATE is missing (or was revoked meanwhile). */
    data object NoPermission : CellInfoResult
}

/**
 * Zadání 53 (D31): the cell detail needs an already granted ACCESS_FINE_LOCATION (required by
 * `requestCellInfoUpdate`) and READ_PHONE_STATE (decision 53 §2: both SIMs, never asked for here
 * on its own). Neither is a new permission.
 */
internal fun cellDetailPermissionsGranted(context: Context): Boolean =
    context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
        context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

/**
 * Reads the cells of one subscription with `TelephonyManager.requestCellInfoUpdate` (API 29+,
 * "from the current subscription", so a `createForSubscriptionId` manager gives one SIM).
 * `getAllCellInfo` is not used: it mixes all radios and, for apps targeting API 29+, returns a
 * possibly stale cache. The answer is mapped to raw readings at once; validation is in `shared`.
 * Nothing is kept here: the caller holds the result only in memory.
 */
internal class CellInfoReader(context: Context) {
    private val app = context.applicationContext

    suspend fun read(subscriptionId: Int, timeoutMs: Long = REQUEST_TIMEOUT_MS): CellInfoResult {
        if (!cellDetailPermissionsGranted(app)) return CellInfoResult.NoPermission
        if (!app.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) return CellInfoResult.Failed
        val telephony = app.getSystemService(TelephonyManager::class.java) ?: return CellInfoResult.Failed
        val tm = try {
            telephony.createForSubscriptionId(subscriptionId)
        } catch (_: RuntimeException) {
            return CellInfoResult.Failed
        }
        val result = withTimeoutOrNull(timeoutMs) { request(tm) } ?: CellInfoResult.Failed
        if (result !is CellInfoResult.Cells || result.readings.isEmpty()) return result
        // The cached signal is optional. A binder failure (including SecurityException) must
        // preserve the successful CellInfo response for this SIM.
        val signalReadings = try {
            tm.signalStrength?.cellSignalStrengths.orEmpty().mapNotNull { it.toReading() }
        } catch (_: RuntimeException) {
            emptyList()
        }
        return result.copy(signalReadings = signalReadings)
    }

    @SuppressLint("MissingPermission") // checked by cellDetailPermissionsGranted; SecurityException is mapped
    private suspend fun request(tm: TelephonyManager): CellInfoResult = suspendCancellableCoroutine { cont ->
        // The callback is light (mapping only); a direct executor avoids a thread hop.
        val direct = Executor { it.run() }
        val callback = object : TelephonyManager.CellInfoCallback() {
            override fun onCellInfo(cellInfo: MutableList<CellInfo>) {
                if (cont.isActive) cont.resume(CellInfoResult.Cells(cellInfo.mapNotNull { it.toReading() }))
            }

            override fun onError(errorCode: Int, detail: Throwable?) {
                if (cont.isActive) cont.resume(CellInfoResult.Failed)
            }
        }
        try {
            tm.requestCellInfoUpdate(direct, callback)
        } catch (_: SecurityException) {
            if (cont.isActive) cont.resume(CellInfoResult.NoPermission)
        } catch (_: RuntimeException) {
            // UnsupportedOperationException (no radio access feature) or a binder failure.
            if (cont.isActive) cont.resume(CellInfoResult.Failed)
        }
    }

    private companion object {
        const val REQUEST_TIMEOUT_MS = 4_000L
    }
}

/** Raw getters of one `CellInfo`; CDMA (deprecated, no network in scope) is dropped. */
internal fun CellInfo.toReading(): CellInfoReading? {
    val status = cellConnectionStatus
    return when (this) {
        is CellInfoLte -> {
            val id = cellIdentity
            val s = cellSignalStrength
            CellInfoReading.Lte(
                registered = isRegistered, connectionStatus = status,
                earfcn = id.earfcn, pci = id.pci, ci = id.ci, tac = id.tac, bandwidthKhz = id.bandwidth,
                bands = if (Build.VERSION.SDK_INT >= 30) id.bands.toList() else emptyList(),
                signal = CellStrengthReading.Lte(s.rsrp, s.rsrq, s.rssnr, s.rssi, s.level),
                timingAdvance = s.timingAdvance,
            )
        }
        is CellInfoNr -> {
            // API 29 declares the base types; the objects are always the NR subclasses.
            val id = cellIdentity as? CellIdentityNr ?: return null
            val s = cellSignalStrength as? CellSignalStrengthNr ?: return null
            CellInfoReading.Nr(
                registered = isRegistered, connectionStatus = status,
                nrarfcn = id.nrarfcn, pci = id.pci, nci = id.nci, tac = id.tac,
                bands = if (Build.VERSION.SDK_INT >= 30) id.bands.toList() else emptyList(),
                signal = CellStrengthReading.Nr(s.ssRsrp, s.ssRsrq, s.ssSinr, s.csiRsrp, s.csiRsrq, s.csiSinr, s.level),
                timingAdvance = if (Build.VERSION.SDK_INT >= 34) s.timingAdvanceMicros else CELL_UNAVAILABLE,
            )
        }
        is CellInfoWcdma, is CellInfoTdscdma -> CellInfoReading.Other(isRegistered, status, CellRat.UMTS)
        is CellInfoGsm -> CellInfoReading.Other(isRegistered, status, CellRat.GSM)
        else -> null
    }
}
