package com.salawat.app.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.salawat.app.data.AvatarLoader
import com.salawat.app.data.DiceBear
import com.salawat.app.data.DiceBearBackgroundMode
import com.salawat.app.data.DiceBearConfig
import com.salawat.app.data.DiceBearStyle
import com.salawat.app.data.DiceBearTraitOption
import com.salawat.app.data.User
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private enum class CreatorTab(val label: String) {
    STYLE("Style"),
    TRAITS("Traits"),
    BACKDROP("Backdrop"),
    ADJUST("Adjust")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AvatarCreatorScreen(
    currentUser: User,
    isSaving: Boolean,
    onClose: () -> Unit,
    onSave: (String) -> Unit
) {
    BackHandler(enabled = !isSaving) {
        onClose()
    }

    val context = LocalContext.current
    val initialConfig = remember(currentUser.id, currentUser.avatarUrl) {
        DiceBear.parseUrl(currentUser.avatarUrl)
            ?: DiceBearConfig(
                style = "adventurer",
                seed = currentUser.displayName.trim().ifEmpty { "Salawat" }
            )
    }

    var config by remember(initialConfig) { mutableStateOf(initialConfig) }
    var selectedTab by remember { mutableStateOf(CreatorTab.STYLE) }
    var selectedCategory by remember { mutableStateOf("All") }

    // Debounced live preview URL
    var previewUrl by remember { mutableStateOf(DiceBear.buildUrl(initialConfig, size = 256)) }
    LaunchedEffect(config) {
        delay(180)
        previewUrl = DiceBear.buildUrl(config, size = 256)
    }

    // Keep previous bitmap visible while loading the next one to avoid flicker
    var previewBitmap by remember { mutableStateOf<Bitmap?>(AvatarLoader.getCachedBitmap(previewUrl)) }
    var loadingPreview by remember { mutableStateOf(false) }
    var previewFailed by remember { mutableStateOf(false) }

    LaunchedEffect(previewUrl) {
        val cached = AvatarLoader.getCachedBitmap(previewUrl)
        if (cached != null) {
            previewBitmap = cached
            loadingPreview = false
            previewFailed = false
        } else {
            loadingPreview = true
            previewFailed = false
            val loaded = AvatarLoader.loadBitmap(context, previewUrl)
            loadingPreview = false
            if (loaded != null) {
                previewBitmap = loaded
            } else {
                previewFailed = true
            }
        }
    }

    // Dynamically load style-specific customization traits from DiceBear schema.json
    var styleTraits by remember { mutableStateOf<List<DiceBearTraitOption>>(emptyList()) }
    var loadingTraits by remember { mutableStateOf(false) }

    LaunchedEffect(config.style) {
        loadingTraits = true
        styleTraits = AvatarLoader.loadStyleTraits(context, config.style)
        loadingTraits = false
    }

    val activeStyleLabel = remember(config.style) {
        DiceBear.STYLES.firstOrNull { it.id == config.style }?.label ?: DiceBear.formatLabel(config.style)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Avatar Studio",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "DiceBear • $activeStyleLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onClose, enabled = !isSaving) {
                        Icon(Icons.Default.Close, contentDescription = "Close Avatar Studio")
                    }
                },
                actions = {
                    Button(
                        onClick = { onSave(DiceBear.buildUrl(config, size = 256)) },
                        enabled = !isSaving,
                        modifier = Modifier.padding(end = 8.dp)
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Saving")
                        } else {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Save")
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Live Preview Stage
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 14.dp, horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier.size(136.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(3.dp, MaterialTheme.colorScheme.primary)
                        ) {
                            val bmp = previewBitmap
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "Avatar preview",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (loadingPreview) {
                                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                                    } else {
                                        Text(
                                            text = if (previewFailed) "Offline" else "Preview",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        if (loadingPreview && previewBitmap != null) {
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(30.dp),
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface,
                                shadowElevation = 2.dp
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = {
                                config = config.copy(
                                    seed = DiceBear.randomSeed(),
                                    styleOptions = emptyMap()
                                )
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Randomize")
                        }
                        OutlinedButton(
                            onClick = {
                                config = config.copy(
                                    style = DiceBear.randomStyleId(),
                                    seed = DiceBear.randomSeed(),
                                    styleOptions = emptyMap()
                                )
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Surprise")
                        }
                        TextButton(
                            onClick = {
                                config = DiceBearConfig(
                                    style = config.style,
                                    seed = currentUser.displayName.trim().ifEmpty { "Salawat" }
                                )
                            }
                        ) {
                            Text("Reset")
                        }
                    }
                }
            }

            // Tab Strip
            PrimaryTabRow(selectedTabIndex = selectedTab.ordinal) {
                CreatorTab.entries.forEach { tab ->
                    Tab(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        text = { Text(tab.label) }
                    )
                }
            }

            // Tab Body
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when (selectedTab) {
                    CreatorTab.STYLE -> StylePickerSection(
                        selectedStyleId = config.style,
                        seed = config.seed,
                        selectedCategory = selectedCategory,
                        onCategorySelected = { selectedCategory = it },
                        onStyleSelected = { styleId ->
                            if (styleId != config.style) {
                                config = config.copy(
                                    style = styleId,
                                    styleOptions = emptyMap()
                                )
                            }
                        }
                    )
                    CreatorTab.TRAITS -> TraitsSection(
                        config = config,
                        styleLabel = activeStyleLabel,
                        traits = styleTraits,
                        loadingTraits = loadingTraits,
                        onSeedChanged = { newSeed ->
                            config = config.copy(seed = newSeed)
                        },
                        onRandomSeed = {
                            config = config.copy(seed = DiceBear.randomSeed())
                        },
                        onStyleOptionsChanged = { newOptions ->
                            config = config.copy(styleOptions = newOptions)
                        }
                    )
                    CreatorTab.BACKDROP -> BackdropSection(
                        config = config,
                        onConfigChange = { config = it }
                    )
                    CreatorTab.ADJUST -> AdjustSection(
                        config = config,
                        onConfigChange = { config = it }
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StylePickerSection(
    selectedStyleId: String,
    seed: String,
    selectedCategory: String,
    onCategorySelected: (String) -> Unit,
    onStyleSelected: (String) -> Unit
) {
    val categories = remember {
        listOf("All") + DiceBear.STYLES.map { it.category }.distinct()
    }
    val filteredStyles = remember(selectedCategory) {
        if (selectedCategory == "All") DiceBear.STYLES
        else DiceBear.STYLES.filter { it.category == selectedCategory }
    }

    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(categories) { cat ->
            FilterChip(
                selected = selectedCategory == cat,
                onClick = { onCategorySelected(cat) },
                label = { Text(cat) }
            )
        }
    }

    val rows = remember(filteredStyles) { filteredStyles.chunked(3) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        rows.forEach { rowStyles ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowStyles.forEach { style ->
                    StyleTile(
                        style = style,
                        seed = seed,
                        selected = style.id == selectedStyleId,
                        onClick = { onStyleSelected(style.id) },
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(3 - rowStyles.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun StyleTile(
    style: DiceBearStyle,
    seed: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val thumbUrl = remember(style.id, seed) {
        DiceBear.stylePreviewUrl(style.id, seed, size = 96)
    }
    var bmp by remember(thumbUrl) { mutableStateOf(AvatarLoader.getCachedBitmap(thumbUrl)) }

    LaunchedEffect(thumbUrl) {
        if (bmp == null) {
            bmp = AvatarLoader.loadBitmap(context, thumbUrl)
        }
    }

    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        border = if (selected) {
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                val loaded = bmp
                if (loaded != null) {
                    Image(
                        bitmap = loaded.asImageBitmap(),
                        contentDescription = style.label,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = style.label.take(2).uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(
                text = style.label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun TraitsSection(
    config: DiceBearConfig,
    styleLabel: String,
    traits: List<DiceBearTraitOption>,
    loadingTraits: Boolean,
    onSeedChanged: (String) -> Unit,
    onRandomSeed: () -> Unit,
    onStyleOptionsChanged: (Map<String, String>) -> Unit
) {
    OutlinedTextField(
        value = config.seed,
        onValueChange = onSeedChanged,
        label = { Text("Avatar Seed") },
        supportingText = { Text("Any word or name deterministically generates a unique avatar.") },
        singleLine = true,
        trailingIcon = {
            IconButton(onClick = onRandomSeed) {
                Icon(Icons.Default.Refresh, contentDescription = "Random seed")
            }
        },
        modifier = Modifier.fillMaxWidth()
    )

    if (loadingTraits) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Loading $styleLabel customization options...",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    } else if (traits.isEmpty()) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Customize this style by changing the seed above, picking a backdrop, or adjusting zoom and rotation.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(12.dp)
            )
        }
    } else {
        traits.forEach { trait ->
            when (trait) {
                is DiceBearTraitOption.Color -> {
                    val selectedHex = config.styleOptions[trait.key]
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = trait.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            item {
                                FilterChip(
                                    selected = selectedHex == null,
                                    onClick = {
                                        onStyleOptionsChanged(config.styleOptions - trait.key)
                                    },
                                    label = { Text("Auto") }
                                )
                            }
                            items(trait.swatches) { hex ->
                                ColorSwatchCircle(
                                    hex = hex,
                                    selected = selectedHex.equals(hex, ignoreCase = true),
                                    onClick = {
                                        onStyleOptionsChanged(config.styleOptions + (trait.key to hex))
                                    }
                                )
                            }
                        }
                    }
                }
                is DiceBearTraitOption.Variant -> {
                    val currentValue = config.styleOptions[trait.key]
                    val currentProb = trait.probabilityKey?.let { config.styleOptions[it] }
                    val isExplicitNone = trait.probabilityKey != null && currentProb == "0" && currentValue == null
                    val isAuto = currentValue == null && !isExplicitNone

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = trait.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            item {
                                FilterChip(
                                    selected = isAuto,
                                    onClick = {
                                        val next = config.styleOptions.toMutableMap()
                                        next.remove(trait.key)
                                        trait.probabilityKey?.let { next.remove(it) }
                                        onStyleOptionsChanged(next)
                                    },
                                    label = { Text("Auto") }
                                )
                            }
                            if (trait.probabilityKey != null) {
                                item {
                                    FilterChip(
                                        selected = isExplicitNone,
                                        onClick = {
                                            val next = config.styleOptions.toMutableMap()
                                            next.remove(trait.key)
                                            next[trait.probabilityKey] = "0"
                                            onStyleOptionsChanged(next)
                                        },
                                        label = { Text("None") }
                                    )
                                }
                            }
                            items(trait.values) { variant ->
                                FilterChip(
                                    selected = currentValue == variant,
                                    onClick = {
                                        val next = config.styleOptions.toMutableMap()
                                        next[trait.key] = variant
                                        trait.probabilityKey?.let { next[it] = "100" }
                                        onStyleOptionsChanged(next)
                                    },
                                    label = { Text(DiceBear.formatLabel(variant)) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackdropSection(
    config: DiceBearConfig,
    onConfigChange: (DiceBearConfig) -> Unit
) {
    Text(
        text = "Background Style",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DiceBearBackgroundMode.entries.forEach { mode ->
            FilterChip(
                selected = config.backgroundMode == mode,
                onClick = {
                    val safeC1 = if (mode == DiceBearBackgroundMode.GRADIENT && config.backgroundColor == "transparent") {
                        "a7f2d9"
                    } else {
                        config.backgroundColor
                    }
                    onConfigChange(
                        config.copy(
                            backgroundMode = mode,
                            backgroundColor = safeC1
                        )
                    )
                },
                label = { Text(mode.label) }
            )
        }
    }

    when (config.backgroundMode) {
        DiceBearBackgroundMode.AUTO -> {
            Text(
                text = "Uses each DiceBear style's default background.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        DiceBearBackgroundMode.SOLID -> {
            Text(
                text = "Solid Color",
                style = MaterialTheme.typography.labelLarge
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DiceBear.BACKGROUND_SWATCHES.forEach { swatch ->
                    ColorSwatchCircle(
                        hex = swatch.hex,
                        selected = config.backgroundColor.equals(swatch.hex, ignoreCase = true),
                        onClick = { onConfigChange(config.copy(backgroundColor = swatch.hex)) }
                    )
                }
            }
        }
        DiceBearBackgroundMode.GRADIENT -> {
            val solidSwatches = remember {
                DiceBear.BACKGROUND_SWATCHES.filter { it.hex != "transparent" }
            }
            val startColor = parseHexColor(config.backgroundColor) ?: Color(0xFFA7F2D9)
            val endColor = parseHexColor(config.backgroundColor2) ?: Color(0xFFFFE5B4)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Brush.horizontalGradient(listOf(startColor, endColor)))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
            )

            Text("Start Color", style = MaterialTheme.typography.labelLarge)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                solidSwatches.forEach { swatch ->
                    ColorSwatchCircle(
                        hex = swatch.hex,
                        selected = config.backgroundColor.equals(swatch.hex, ignoreCase = true),
                        onClick = { onConfigChange(config.copy(backgroundColor = swatch.hex)) }
                    )
                }
            }

            Text("End Color", style = MaterialTheme.typography.labelLarge)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                solidSwatches.forEach { swatch ->
                    ColorSwatchCircle(
                        hex = swatch.hex,
                        selected = config.backgroundColor2.equals(swatch.hex, ignoreCase = true),
                        onClick = { onConfigChange(config.copy(backgroundColor2 = swatch.hex)) }
                    )
                }
            }
        }
    }
}

@Composable
private fun AdjustSection(
    config: DiceBearConfig,
    onConfigChange: (DiceBearConfig) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Flip Horizontally",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Mirror the avatar left-to-right",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = config.flip,
                onCheckedChange = { onConfigChange(config.copy(flip = it)) }
            )
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Zoom / Scale", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Text("${config.scale}%", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            Slider(
                value = config.scale.toFloat(),
                onValueChange = { raw ->
                    val snapped = ((raw / 5f).roundToInt() * 5).coerceIn(50, 150)
                    onConfigChange(config.copy(scale = snapped))
                },
                valueRange = 50f..150f,
                steps = 19
            )
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Rotation", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Text("${config.rotate}°", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            Slider(
                value = config.rotate.toFloat(),
                onValueChange = { raw ->
                    val snapped = ((raw / 15f).roundToInt() * 15).coerceIn(0, 360) % 360
                    onConfigChange(config.copy(rotate = snapped))
                },
                valueRange = 0f..345f,
                steps = 22
            )
        }
    }
}

@Composable
private fun ColorSwatchCircle(
    hex: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val isTransparent = hex.equals("transparent", ignoreCase = true)
    val swatchColor = if (isTransparent) Color.White else (parseHexColor(hex) ?: Color.LightGray)
    val checkTint = if (swatchColor.luminance() > 0.5f) Color.Black else Color.White

    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(swatchColor)
            .border(
                width = if (selected) 2.5.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                shape = CircleShape
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = "Selected color",
                tint = checkTint,
                modifier = Modifier.size(20.dp)
            )
        } else if (isTransparent) {
            Text(
                text = "∅",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun parseHexColor(hex: String): Color? {
    val clean = hex.trim().removePrefix("#")
    if (clean.length != 6) return null
    val rgb = clean.toLongOrNull(16) ?: return null
    return Color((0xFF000000L or rgb).toInt())
}
