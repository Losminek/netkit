package cz.netkit.app.lan

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import cz.netkit.app.R
import cz.netkit.app.ui.KeyValueRow
import cz.netkit.app.ui.NeutralButton
import cz.netkit.app.ui.Panel
import cz.netkit.app.ui.StatusBanner
import cz.netkit.app.ui.StatusKind
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.lan.*

internal fun LazyListScope.subnetCalculator(
    input: String, interpretation: MaskInterpretation, onInput: (String, MaskInterpretation) -> Unit,
    splitPrefix: String, onSplit: (String) -> Unit,
) {
    val result = calculateSubnet(input, interpretation)
    item("subnet_fields") {
        Panel {
            Field(input, { onInput(it, MaskInterpretation.NETMASK) }, R.string.lan_subnet_input, true, Modifier.testTag("subnet_input"), mono = true)
            result?.ambiguousInterpretation?.let { current ->
                val isMask = current == MaskInterpretation.NETMASK
                NeutralButton(stringResource(if (isMask) R.string.lan_using_mask else R.string.lan_using_wildcard, result.subnet.prefix), {
                    onInput(input, if (isMask) MaskInterpretation.WILDCARD else MaskInterpretation.NETMASK)
                })
            }
            if (result == null && input.isNotBlank()) StatusBanner(stringResource(R.string.lan_subnet_invalid), StatusKind.ERROR)
        }
    }
    if (result == null) return
    item("subnet_details") {
        Panel {
            val rangeLabel = when (result.range) {
                AddressRange.PRIVATE -> R.string.lan_range_private
                AddressRange.CGNAT -> R.string.lan_range_cgnat
                AddressRange.LINK_LOCAL -> R.string.lan_range_link_local
                AddressRange.LOOPBACK -> R.string.lan_range_loopback
                AddressRange.MULTICAST -> R.string.lan_range_multicast
                AddressRange.DOCUMENTATION -> R.string.lan_range_documentation
                AddressRange.MIXED -> R.string.lan_range_mixed
                AddressRange.OTHER -> R.string.lan_range_other
            }
            Column {
                CopyValue(ipv4Text(result.subnet.network), R.string.lan_subnet_network, showDivider = false)
                CopyValue(result.mask, R.string.lan_subnet_mask)
                CopyValue(result.wildcard, R.string.lan_subnet_wildcard)
                CopyValue(result.broadcast ?: stringResource(R.string.lan_subnet_no_broadcast),
                    R.string.lan_subnet_broadcast, monospace = result.broadcast != null)
                CopyValue(result.firstHost, R.string.lan_subnet_first)
                CopyValue(result.lastHost, R.string.lan_subnet_last)
                CopyValue(result.subnet.hostCount.toString(), R.string.lan_subnet_hosts, monospace = false)
                CopyValue(stringResource(rangeLabel), R.string.lan_subnet_range, monospace = false)
                CopyValue(result.addressClass.name, R.string.lan_subnet_class, monospace = false)
            }
        }
    }
    val split = splitPrefix.toIntOrNull()?.let(result::split)
    item("subnet_split") {
        Panel {
            Field(splitPrefix, onSplit, R.string.lan_subnet_split, true, number = true)
            if (splitPrefix.isNotBlank() && split == null)
                StatusBanner(stringResource(R.string.lan_subnet_split_invalid, result.subnet.prefix), StatusKind.ERROR)
        }
    }
    if (split != null) {
        items(split.rows, key = { "subnet_$it" }) { CopyValue(it.toString()) }
        if (split.remaining > 0) item {
            // A /0 split into /32s exceeds Int.MAX_VALUE. Keep the full count for display.
            val quantity = split.remaining.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            Text(pluralStringResource(R.plurals.lan_subnet_remaining, quantity, split.remaining))
        }
    }
}

@Composable
private fun CopyValue(value: String, label: Int? = null, monospace: Boolean = true, showDivider: Boolean = true) {
    val context = LocalContext.current
    val action = stringResource(R.string.lan_copy_value)
    val onCopy = {
        val copied = copy(context, value)
        if (!copied || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(context, if (copied) R.string.lan_value_copied else R.string.lan_copy_failed, Toast.LENGTH_SHORT).show()
        }
    }
    Box(
        Modifier.fillMaxWidth().combinedClickable(onClickLabel = action, onLongClickLabel = action,
            onClick = onCopy, onLongClick = onCopy).semantics(mergeDescendants = true) {},
    ) {
        if (label == null) Text(value, style = NetKitType.address)
        else KeyValueRow(stringResource(label), value, monospace = monospace, showDivider = showDivider)
    }
}
