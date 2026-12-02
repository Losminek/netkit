package cz.netkit.app.speed

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import cz.netkit.app.R
import cz.netkit.app.ui.SectionCard
import cz.netkit.shared.speed.Iperf3Options
import cz.netkit.shared.speed.validIperf3Host

private val iperfRateRange = "0.01".toBigDecimal().."1000000".toBigDecimal()

data class Iperf3Form(val host: String = "", val port: String = "5201", val streams: String = "1",
    val seconds: String = "10", val reverse: Boolean = false, val rateMbps: String = "") {
    internal val rateBitsPerSecond: Long? get() {
        if (rateMbps.isEmpty()) return 0L
        val mbps = rateMbps.replace(',', '.').toBigDecimalOrNull() ?: return null
        if (mbps.signum() == 0) return 0L
        return mbps.takeIf { it in iperfRateRange }?.movePointRight(6)?.toLong()
    }

    val options: Iperf3Options? get() {
        if (!validIperf3Host(host) || port.toIntOrNull() !in 1..65535) return null
        val count = streams.toIntOrNull()?.takeIf { it in 1..8 } ?: return null
        val duration = seconds.toIntOrNull()?.takeIf { it in 3..30 } ?: return null
        val rate = rateBitsPerSecond ?: return null
        return Iperf3Options(count, duration, reverse, rate)
    }
}

@Composable
internal fun Iperf3Settings(form: Iperf3Form, enabled: Boolean, change: (Iperf3Form) -> Unit) {
    SectionCard(stringResource(R.string.iperf_title)) {
        @Composable fun field(value: String, label: Int, tag: String, keyboard: KeyboardType, edit: (String) -> Unit) {
            OutlinedTextField(value, edit, Modifier.fillMaxWidth().testTag(tag), enabled = enabled, singleLine = true,
                label = { Text(stringResource(label)) }, keyboardOptions = KeyboardOptions(keyboardType = keyboard))
        }
        field(form.host, R.string.iperf_host, "iperf_host", KeyboardType.Uri) { if (it.length <= 253) change(form.copy(host = it.trim())) }
        field(form.port, R.string.iperf_port, "iperf_port", KeyboardType.Number) { if (it.length <= 5) change(form.copy(port = it)) }
        field(form.streams, R.string.iperf_streams, "iperf_streams", KeyboardType.Number) { if (it.length <= 2) change(form.copy(streams = it)) }
        field(form.seconds, R.string.iperf_seconds, "iperf_seconds", KeyboardType.Number) { if (it.length <= 2) change(form.copy(seconds = it)) }
        OutlinedTextField(form.rateMbps, { if (it.length <= 16) change(form.copy(rateMbps = it)) },
            Modifier.fillMaxWidth().testTag("iperf_rate"), enabled = enabled, singleLine = true,
            label = { Text(stringResource(R.string.iperf_rate)) }, isError = form.rateBitsPerSecond == null,
            supportingText = { Text(stringResource(R.string.iperf_rate_range)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        FilterChip(selected = form.reverse, onClick = { change(form.copy(reverse = !form.reverse)) }, enabled = enabled,
            label = { Text(stringResource(if (form.reverse) R.string.iperf_reverse else R.string.iperf_forward)) },
            modifier = Modifier.testTag("iperf_reverse"))
        Text(stringResource(R.string.iperf_load))
    }
}
