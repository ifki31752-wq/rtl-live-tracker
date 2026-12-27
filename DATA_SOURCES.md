# RTL data sources (checked 27 December 2026)

| Question | Finding |
|---|---|
| Documented public GPS API | None found. |
| Vehicle tracking endpoint | Yes: the one RTL's own website calls. No key or login. Undocumented. |
| GTFS Realtime | None found. |
| Official route/stop dataset | No official GTFS found. RTL's website service returns routes, stops and timetables; MTCC publishes route map PDFs on mtcc.mv. A third-party GTFS build exists (github.com/eexaan/Wayfinders). |
| Authorised access for third parties | None published. Ask MTCC (below). |

## Endpoints used (base `https://bo.rtl.mv:4455/maldives/api/`)

| Method and path | Body | Returns |
|---|---|---|
| GET `booking/v2/bus/routedetails` | | routes, stops, coordinates, upcoming scheduled times |
| POST `booking/v2/bus/roadshape` | `{"routeCode":"133"}` | route geometry (GeoJSON) |
| POST `booking/v1/bus/livecoordinates` | `{"routeCode":"132"}` | `busCode`, `plateNumber`, `latitude`, `longitude` |
| POST `gps-engine/eta/all-stops-of-route` | `{"routeCode":"132"}` | text estimates per stop and vehicle |

`routeCode` is the numeric `code` (R2 is `132`), not the route number.

## How this was established
From a browser capture of rtl.mv and response snapshots published in two public repositories:
github.com/mismaah/rtli and github.com/eexaan/Wayfinders. The parsers in this app were run against
those captures (15 routes, 97 distinct stops). No live request to RTL has been made from the build
environment: its connection to port 4455 was closed.

## Limits of the data
- No GPS timestamp, speed or heading. "Last GPS update" is when the phone received the position;
  direction is inferred from movement.
- Positions change about every 11 s (measured by the rtli author).
- The ETA feed behaves like a countdown only for the stop just ahead of a bus (rtli author's finding).
  The app shows only that one, only up to 15 minutes. It has not been checked against real arrivals.
- Timetables contain only departures still to come.

## Permission to request from MTCC
These services appear intended for RTL's own site. Before publishing or sharing the app widely,
get written permission. Contact MTCC (hotline 1650, or through mtcc.mv). Suggested message:

> Subject: Permission to use RTL bus tracking data
>
> I am building an independent app that shows RTL bus positions in Malé and Hulhumalé. I would like
> written permission to use RTL's route, stop, live-location and arrival-estimate services
> (bo.rtl.mv:4455), or access to an official API or GTFS / GTFS-Realtime feed. Please tell me any
> terms, rate limits, credentials and attribution you require.

If MTCC issues a different base URL, change `RTL_BASE_URL` in `app/build.gradle.kts`. If it issues
a key or token, add it as an OkHttp interceptor in `data/RtlApi.kt`. No credentials exist to obtain today.
