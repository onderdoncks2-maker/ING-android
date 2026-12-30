export interface CapturedLocation {
  label: string;
  latitude?: number;
  longitude?: number;
}

interface NominatimResponse {
  display_name?: string;
  address?: {
    road?: string;
    pedestrian?: string;
    house_number?: string;
    suburb?: string;
    city?: string;
    town?: string;
    village?: string;
    municipality?: string;
    county?: string;
  };
}

export function formatCoords(lat: number, lon: number): string {
  return `${lat.toFixed(4)}, ${lon.toFixed(4)}`;
}

export function buildOpenStreetMapEmbedUrl(lat: number, lon: number): string {
  const deltaLat = 0.004;
  const deltaLon = 0.0065;
  const left = (lon - deltaLon).toFixed(6);
  const bottom = (lat - deltaLat).toFixed(6);
  const right = (lon + deltaLon).toFixed(6);
  const top = (lat + deltaLat).toFixed(6);
  return `https://www.openstreetmap.org/export/embed.html?bbox=${left}%2C${bottom}%2C${right}%2C${top}&layer=mapnik&marker=${lat.toFixed(6)}%2C${lon.toFixed(6)}`;
}

export function buildOpenStreetMapUrl(lat?: number, lon?: number, label?: string): string {
  if (typeof lat === 'number' && typeof lon === 'number' && Number.isFinite(lat) && Number.isFinite(lon)) {
    return `https://www.openstreetmap.org/?mlat=${lat.toFixed(6)}&mlon=${lon.toFixed(6)}#map=16/${lat.toFixed(6)}/${lon.toFixed(6)}`;
  }
  const query = (label || '').trim();
  return `https://www.openstreetmap.org/search?query=${encodeURIComponent(query)}`;
}

async function reverseGeocode(lat: number, lon: number): Promise<string> {
  const fallback = formatCoords(lat, lon);
  if (typeof fetch === 'undefined') return fallback;

  const controller = new AbortController();
  const timer = window.setTimeout(() => controller.abort(), 4000);
  try {
    const url = `https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=${encodeURIComponent(
      lat
    )}&lon=${encodeURIComponent(lon)}&accept-language=nl`;
    const res = await fetch(url, {
      signal: controller.signal,
      headers: { Accept: 'application/json' },
    });
    if (!res.ok) return fallback;
    const data = (await res.json()) as NominatimResponse;
    const addr = data.address;
    if (!addr) {
      return data.display_name?.split(',').slice(0, 2).join(',').trim() || fallback;
    }

    const road = (addr.road || addr.pedestrian || '').trim();
    const houseNo = (addr.house_number || '').trim();
    const street = [road, houseNo].filter(Boolean).join(' ').trim();
    const city = (addr.city || addr.town || addr.village || addr.municipality || addr.suburb || addr.county || '').trim();

    const parts = [street, city].filter(Boolean);
    if (parts.length > 0) return parts.join(', ');
    return data.display_name?.split(',').slice(0, 2).join(',').trim() || fallback;
  } catch {
    return fallback;
  } finally {
    window.clearTimeout(timer);
  }
}

export function captureLocationInfo(): Promise<CapturedLocation> {
  if (typeof navigator === 'undefined' || !navigator.geolocation) {
    return Promise.resolve({ label: '' });
  }

  return new Promise((resolve) => {
    let settled = false;
    const finish = (value: CapturedLocation) => {
      if (!settled) {
        settled = true;
        resolve(value);
      }
    };

    const guardTimer = window.setTimeout(() => finish({ label: '' }), 6500);

    try {
      navigator.geolocation.getCurrentPosition(
        (pos) => {
          window.clearTimeout(guardTimer);
          const { latitude, longitude } = pos.coords;
          void reverseGeocode(latitude, longitude).then((label) =>
            finish({ label, latitude, longitude })
          );
        },
        () => {
          window.clearTimeout(guardTimer);
          finish({ label: '' });
        },
        {
          enableHighAccuracy: false,
          timeout: 5000,
          maximumAge: 45_000,
        }
      );
    } catch {
      window.clearTimeout(guardTimer);
      finish({ label: '' });
    }
  });
}

export async function captureLocationLabel(): Promise<string> {
  const info = await captureLocationInfo();
  return info.label;
}
