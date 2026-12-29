package net.akadventure.bendcast.core.route

import net.akadventure.bendcast.core.geo.LatLon

data class PlaceHit(
    val name: String,
    val point: LatLon,
)

data class RouteManeuver(
    val id: String,
    val point: LatLon,
    val distanceAlongM: Double,
    val direction: String,
    val modifier: String,
    val streetName: String?,
    val instruction: String,
    val arrive: Boolean = false,
)

data class ActiveRoute(
    val name: String,
    val destination: LatLon,
    val destinationName: String,
    val points: List<LatLon>,
    val maneuvers: List<RouteManeuver>,
    val source: String,
)

data class RouteProgress(
    val point: LatLon,
    val distanceAlongM: Double,
    val offRouteM: Double,
    val headingDeg: Double,
) {
    val offRoute: Boolean get() = offRouteM > RouteGuide.OFF_ROUTE_M
}

data class DestinationHint(
    val point: LatLon? = null,
    val query: String? = null,
    val resolveUrl: String? = null,
)
