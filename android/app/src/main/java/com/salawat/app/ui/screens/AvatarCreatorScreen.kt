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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import com.salawat.app.data.AvataaarsConfig
import com.salawat.app.data.AvatarBackgroundMode
import com.salawat.app.data.AvatarLoader
import com.salawat.app.data.AvatarSwatch
import com.salawat.app.data.DiceBear
import com.salawat.app.data.TopCategory
import com.salawat.app.data.User
import kotlinx.coroutines.delay

private enum class BuilderTab(val label: String) {
    HAIR("Hair"),
    SKIN("Skin"),
    EYES("Eyes"),
    BROWS("Brows"),
    MOUTH("Mouth"),
    BEARD("Beard"),
    GLASSES("Glasses"),
    OUTFIT("Outfit"),
    BACKDROP("Backdrop")
}

private data class VisualOptionItem(
    val key: String,
    val label: String,
    val previewUrl: String,
    val selected: Boolean,
    val onSelect: () -> Unit
)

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
    val starterConfig = remember(currentUser.id, currentUser.displayName) {
        DiceBear.defaultConfigForName(currentUser.displayName)
    }
    val initialConfig = remember(currentUser.id, currentUser.avatarUrl, starterConfig) {
        DiceBear.parseUrl(currentUser.avatarUrl) ?: starterConfig
    }

    var config by remember(initialConfig) { mutableStateOf(initialConfig) }
    var selectedTab by remember { mutableStateOf(BuilderTab.HAIR) }
    var topCategory by remember { mutableStateOf(TopCategory.ALL) }

    // Debounced live preview URL
    var previewUrl by remember { mutableStateOf(DiceBear.buildUrl(initialConfig, size = 256)) }
    LaunchedEffect(config) {
        delay(120)
        previewUrl = DiceBear.buildUrl(config, size = 256)
    }

    // Zero-flicker preview loader: keep previous bitmap visible while loading next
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Customize Avatar",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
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
            // Compact Live Preview Stage
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp, horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier.size(132.dp),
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
                                    .size(28.dp),
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface,
                                shadowElevation = 2.dp
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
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
                            onClick = { config = DiceBear.randomConfig() },
                            enabled = !isSaving,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Randomize")
                        }
                        TextButton(
                            onClick = { config = starterConfig },
                            enabled = !isSaving
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Reset")
                        }
                    }
                }
            }

            // Memoji-style Scrollable Category Bar
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 6.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(BuilderTab.entries) { tab ->
                    FilterChip(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        label = {
                            Text(
                                text = tab.label,
                                fontWeight = if (selectedTab == tab) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    )
                }
            }
            HorizontalDivider()

            // Category Body
            val scrollState = rememberScrollState()
            LaunchedEffect(selectedTab) {
                scrollState.scrollTo(0)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(scrollState)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when (selectedTab) {
                    BuilderTab.HAIR -> HairSection(
                        config = config,
                        topCategory = topCategory,
                        onCategoryChange = { topCategory = it },
                        onConfigChange = { config = it }
                    )
                    BuilderTab.SKIN -> SkinSection(
                        config = config,
                        onConfigChange = { config = it }
                    )
                    BuilderTab.EYES -> EyesSection(
                        config = config,
                        onConfigChange = { config = it }
                    )
                    BuilderTab.BROWS -> BrowsSection(
                        config = config,
                        onConfigChange = { config = it }
                    )
                    BuilderTab.MOUTH -> MouthSection(
                        config = config,
                        onConfigChange = { config = it }
                    )
                    BuilderTab.BEARD -> BeardSection(
                        config = config,
                        onConfigChange = { config = it }
                    )
                    BuilderTab.GLASSES -> GlassesSection(
                        config = config,
                        onConfigChange = { config = it }
                    )
                    BuilderTab.OUTFIT -> OutfitSection(
                        config = config,
                        onConfigChange = { config = it }
                    )
                    BuilderTab.BACKDROP -> BackdropSection(
                        config = config,
                        onConfigChange = { config = it }
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun HairSection(
    config: AvataaarsConfig,
    topCategory: TopCategory,
    onCategoryChange: (TopCategory) -> Unit,
    onConfigChange: (AvataaarsConfig) -> Unit
) {
    val showHeadwearColor = topCategory == TopCategory.HEADWEAR ||
        (topCategory == TopCategory.ALL && config.isHeadwearTop)

    if (config.top != null || topCategory == TopCategory.HEADWEAR) {
        if (showHeadwearColor) {
            ColorSwatchStrip(
                title = "Headwear Color",
                swatches = DiceBear.FABRIC_SWATCHES,
                selectedHex = config.hatColor,
                onSelect = { hex -> onConfigChange(config.copy(hatColor = hex)) }
            )
        } else {
            ColorSwatchStrip(
                title = "Hair Color",
                swatches = DiceBear.HAIR_SWATCHES,
                selectedHex = config.hairColor,
                onSelect = { hex ->
                    onConfigChange(
                        config.copy(
                            hairColor = hex,
                            facialHairColor = if (config.facialHair == null) hex else config.facialHairColor
                        )
                    )
                }
            )
        }
    }

    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(TopCategory.entries) { cat ->
            FilterChip(
                selected = topCategory == cat,
                onClick = { onCategoryChange(cat) },
                label = { Text(cat.label) }
            )
        }
    }

    val filtered = remember(topCategory) {
        if (topCategory == TopCategory.ALL) DiceBear.TOP_OPTIONS
        else DiceBear.TOP_OPTIONS.filter { it.category == topCategory }
    }

    val items = remember(filtered, config.skinColor, config.hairColor, config.hatColor, config.top) {
        filtered.map { opt ->
            VisualOptionItem(
                key = opt.id ?: "none",
                label = opt.label,
                previewUrl = DiceBear.topPreviewUrl(config, opt.id),
                selected = config.top == opt.id,
                onSelect = { onConfigChange(config.copy(top = opt.id)) }
            )
        }
    }

    VisualOptionGrid(items = items)
}

@Composable
private fun SkinSection(
    config: AvataaarsConfig,
    onConfigChange: (AvataaarsConfig) -> Unit
) {
    Text(
        text = "Skin Tone",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold
    )
    val items = remember(config.top, config.hairColor, config.hatColor, config.skinColor) {
        DiceBear.SKIN_SWATCHES.map { swatch ->
            VisualOptionItem(
                key = swatch.hex,
                label = swatch.name,
                previewUrl = DiceBear.skinPreviewUrl(config, swatch.hex),
                selected = config.skinColor.equals(swatch.hex, ignoreCase = true),
                onSelect = { onConfigChange(config.copy(skinColor = swatch.hex)) }
            )
        }
    }
    VisualOptionGrid(items = items)
}

@Composable
private fun EyesSection(
    config: AvataaarsConfig,
    onConfigChange: (AvataaarsConfig) -> Unit
) {
    Text(
        text = "Eyes",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold
    )
    val items = remember(config.skinColor, config.top, config.hairColor, config.hatColor, config.eyes) {
        DiceBear.EYES_OPTIONS.map { opt ->
            val id = opt.id ?: "default"
            VisualOptionItem(
                key = id,
                label = opt.label,
                previewUrl = DiceBear.eyesPreviewUrl(config, id),
                selected = config.eyes == id,
                onSelect = { onConfigChange(config.copy(eyes = id)) }
            )
        }
    }
    VisualOptionGrid(items = items)
}

@Composable
private fun BrowsSection(
    config: AvataaarsConfig,
    onConfigChange: (AvataaarsConfig) -> Unit
) {
    Text(
        text = "Eyebrows",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold
    )
    val items = remember(config.skinColor, config.top, config.hairColor, config.hatColor, config.eyebrows) {
        DiceBear.EYEBROWS_OPTIONS.map { opt ->
            val id = opt.id ?: "defaultNatural"
            VisualOptionItem(
                key = id,
                label = opt.label,
                previewUrl = DiceBear.eyebrowsPreviewUrl(config, id),
                selected = config.eyebrows == id,
                onSelect = { onConfigChange(config.copy(eyebrows = id)) }
            )
        }
    }
    VisualOptionGrid(items = items)
}

@Composable
private fun MouthSection(
    config: AvataaarsConfig,
    onConfigChange: (AvataaarsConfig) -> Unit
) {
    Text(
        text = "Mouth",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold
    )
    val items = remember(config.skinColor, config.top, config.hairColor, config.hatColor, config.mouth) {
        DiceBear.MOUTH_OPTIONS.map { opt ->
            val id = opt.id ?: "smile"
            VisualOptionItem(
                key = id,
                label = opt.label,
                previewUrl = DiceBear.mouthPreviewUrl(config, id),
                selected = config.mouth == id,
                onSelect = { onConfigChange(config.copy(mouth = id)) }
            )
        }
    }
    VisualOptionGrid(items = items)
}

@Composable
private fun BeardSection(
    config: AvataaarsConfig,
    onConfigChange: (AvataaarsConfig) -> Unit
) {
    if (config.facialHair != null) {
        ColorSwatchStrip(
            title = "Beard Color",
            swatches = DiceBear.HAIR_SWATCHES,
            selectedHex = config.facialHairColor,
            onSelect = { hex -> onConfigChange(config.copy(facialHairColor = hex)) }
        )
    }

    Text(
        text = "Facial Hair",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold
    )
    val items = remember(config.skinColor, config.hairColor, config.facialHairColor, config.facialHair) {
        DiceBear.FACIAL_HAIR_OPTIONS.map { opt ->
            VisualOptionItem(
                key = opt.id ?: "none",
                label = opt.label,
                previewUrl = DiceBear.facialHairPreviewUrl(config, opt.id),
                selected = config.facialHair == opt.id,
                onSelect = {
                    val nextColor = if (config.facialHair == null && opt.id != null) {
                        config.hairColor
                    } else {
                        config.facialHairColor
                    }
                    onConfigChange(config.copy(facialHair = opt.id, facialHairColor = nextColor))
                }
            )
        }
    }
    VisualOptionGrid(items = items)
}

@Composable
private fun GlassesSection(
    config: AvataaarsConfig,
    onConfigChange: (AvataaarsConfig) -> Unit
) {
    if (config.accessories != null) {
        ColorSwatchStrip(
            title = "Frame Color",
            swatches = DiceBear.FABRIC_SWATCHES,
            selectedHex = config.accessoriesColor,
            onSelect = { hex -> onConfigChange(config.copy(accessoriesColor = hex)) }
        )
    }

    Text(
        text = "Glasses & Eyewear",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold
    )
    val items = remember(
        config.skinColor,
        config.top,
        config.hairColor,
        config.hatColor,
        config.accessoriesColor,
        config.accessories
    ) {
        DiceBear.ACCESSORIES_OPTIONS.map { opt ->
            VisualOptionItem(
                key = opt.id ?: "none",
                label = opt.label,
                previewUrl = DiceBear.accessoriesPreviewUrl(config, opt.id),
                selected = config.accessories == opt.id,
                onSelect = { onConfigChange(config.copy(accessories = opt.id)) }
            )
        }
    }
    VisualOptionGrid(items = items)
}

@Composable
private fun OutfitSection(
    config: AvataaarsConfig,
    onConfigChange: (AvataaarsConfig) -> Unit
) {
    ColorSwatchStrip(
        title = "Outfit Color",
        swatches = DiceBear.FABRIC_SWATCHES,
        selectedHex = config.clothesColor,
        onSelect = { hex -> onConfigChange(config.copy(clothesColor = hex)) }
    )

    Text(
        text = "Outfit Style",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold
    )
    val outfitItems = remember(config.skinColor, config.clothesColor, config.clothingGraphic, config.clothing) {
        DiceBear.CLOTHING_OPTIONS.map { opt ->
            val id = opt.id ?: "hoodie"
            VisualOptionItem(
                key = id,
                label = opt.label,
                previewUrl = DiceBear.clothingPreviewUrl(config, id),
                selected = config.clothing == id,
                onSelect = { onConfigChange(config.copy(clothing = id)) }
            )
        }
    }
    VisualOptionGrid(items = outfitItems)

    if (config.clothing == "graphicShirt") {
        Text(
            text = "Shirt Graphic",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        val graphicItems = remember(config.skinColor, config.clothesColor, config.clothingGraphic) {
            DiceBear.GRAPHIC_OPTIONS.map { opt ->
                val id = opt.id ?: "diamond"
                VisualOptionItem(
                    key = id,
                    label = opt.label,
                    previewUrl = DiceBear.graphicPreviewUrl(config, id),
                    selected = config.clothingGraphic == id,
                    onSelect = { onConfigChange(config.copy(clothingGraphic = id)) }
                )
            }
        }
        VisualOptionGrid(items = graphicItems)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackdropSection(
    config: AvataaarsConfig,
    onConfigChange: (AvataaarsConfig) -> Unit
) {
    Text(
        text = "Background Style",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AvatarBackgroundMode.entries.forEach { mode ->
            FilterChip(
                selected = config.backgroundMode == mode,
                onClick = { onConfigChange(config.copy(backgroundMode = mode)) },
                label = { Text(mode.label) }
            )
        }
    }

    when (config.backgroundMode) {
        AvatarBackgroundMode.SOLID -> {
            Text("Color", style = MaterialTheme.typography.labelLarge)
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
        AvatarBackgroundMode.GRADIENT -> {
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
                DiceBear.BACKGROUND_SWATCHES.forEach { swatch ->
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
                DiceBear.BACKGROUND_SWATCHES.forEach { swatch ->
                    ColorSwatchCircle(
                        hex = swatch.hex,
                        selected = config.backgroundColor2.equals(swatch.hex, ignoreCase = true),
                        onClick = { onConfigChange(config.copy(backgroundColor2 = swatch.hex)) }
                    )
                }
            }
        }
    }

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
                    text = "Mirror your avatar left-to-right",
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
}

@Composable
private fun ColorSwatchStrip(
    title: String,
    swatches: List<AvatarSwatch>,
    selectedHex: String,
    onSelect: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(swatches, key = { it.hex }) { swatch ->
                ColorSwatchCircle(
                    hex = swatch.hex,
                    selected = selectedHex.equals(swatch.hex, ignoreCase = true),
                    onClick = { onSelect(swatch.hex) }
                )
            }
        }
    }
}

@Composable
private fun VisualOptionGrid(items: List<VisualOptionItem>) {
    val rows = remember(items) { items.chunked(3) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowItems.forEach { item ->
                    VisualOptionTile(
                        item = item,
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(3 - rowItems.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun VisualOptionTile(
    item: VisualOptionItem,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var bmp by remember(item.previewUrl) {
        mutableStateOf<Bitmap?>(AvatarLoader.getCachedBitmap(item.previewUrl))
    }

    LaunchedEffect(item.previewUrl) {
        if (bmp == null) {
            bmp = AvatarLoader.loadThumbnail(context, item.previewUrl)
        }
    }

    Card(
        modifier = modifier.clickable(onClick = item.onSelect),
        shape = RoundedCornerShape(14.dp),
        border = if (item.selected) {
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        colors = CardDefaults.cardColors(
            containerColor = if (item.selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        )
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFF1F5F9)),
                    contentAlignment = Alignment.Center
                ) {
                    val loaded = bmp
                    if (loaded != null) {
                        Image(
                            bitmap = loaded.asImageBitmap(),
                            contentDescription = item.label,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                Text(
                    text = item.label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (item.selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }

            if (item.selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Selected",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ColorSwatchCircle(
    hex: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val swatchColor = parseHexColor(hex) ?: Color.LightGray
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
        }
    }
}

private fun parseHexColor(hex: String): Color? {
    val clean = hex.trim().removePrefix("#")
    if (clean.length != 6) return null
    val rgb = clean.toLongOrNull(16) ?: return null
    return Color((0xFF000000L or rgb).toInt())
}
