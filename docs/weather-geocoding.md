# Weather city lookup

Android Geocoder remains the first choice. Its availability check and lookup run on the
existing isolated Binder worker, with a three-second caller timeout. An absent backend,
an empty answer, a failure or a timeout can use the approved BigDataCloud client-side
fallback, without an API key or new dependency.

The fallback receives only the latest device GPS fix: finite/in-range coordinates,
monotonic age at most 60 seconds, and within one kilometre of the weather request.
It never submits preference coordinates or a disk-restored location. No IP-based city
fallback is requested. Coordinates and IP are sent directly from the device; BigDataCloud
uses GPS/IP pairings to improve IP geolocation. The project owner approved this provider
and data use. Distribution to other users must communicate that data use as well.

The existing weather request gate (15 minutes normally, 5 minutes for movement/recovery)
and coordinate-cell city cache also limit this fallback. HTTP has a five-second total
timeout; cancellation closes the call, and errors leave the weather reading intact.

- https://www.bigdatacloud.com/docs/api-domains
- https://www.bigdatacloud.com/docs/article/why-is-reverse-geocoding-api-free
