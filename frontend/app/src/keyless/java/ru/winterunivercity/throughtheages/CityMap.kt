package ru.winterunivercity.throughtheages

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
internal fun CityMap(points: List<Marker>, modifier: Modifier, location: MapLocationTarget?, onMonumentClick: (String) -> Unit, route: MonumentRoute?) {
    OpenStreetMap(points, modifier, location, onMonumentClick, route)
}
