import { createClient } from "@supabase/supabase-js";

export function createDb(env = process.env) {
  const rawUrl = String(env.SUPABASE_URL ?? "").trim();
  const url = rawUrl.replace(/\/rest\/v1\/?$/, "").replace(/\/+$/, "");
  const key = String(env.SUPABASE_SERVICE_ROLE_KEY ?? "")
    .trim()
    .replace(/^["']|["']$/g, "");
  if (!url || !key) {
    throw new Error("Faltan SUPABASE_URL o SUPABASE_SERVICE_ROLE_KEY");
  }
  const client = createClient(url, key, {
    auth: { persistSession: false, autoRefreshToken: false },
  });

  async function insertDevice(deviceId, deviceName, receivedAt) {
    const { error: createError } = await client.from("devices").upsert(
      {
        device_id: deviceId,
        display_name: deviceName ?? deviceId,
        created_at: receivedAt,
        last_seen_at: receivedAt,
      },
      { onConflict: "device_id", ignoreDuplicates: true }
    );
    if (createError) throw createError;

    const update = { last_seen_at: receivedAt };
    if (deviceName) update.display_name = deviceName;
    const { error: updateError } = await client
      .from("devices")
      .update(update)
      .eq("device_id", deviceId);
    if (updateError) throw updateError;
  }

  async function insertRows(table, rows) {
    if (rows.length === 0) return 0;
    const { data, error } = await client
      .from(table)
      .upsert(rows, { onConflict: "device_id,id", ignoreDuplicates: true })
      .select("id");
    if (error) throw error;
    return Array.isArray(data) ? data.length : 0;
  }

  return {
    async ingest(payload) {
      await insertDevice(payload.device_id, payload.device_name, payload.received_at);
      const locationsInserted = await insertRows("locations", payload.locations);
      const notificationsInserted = await insertRows("notifications", payload.notifications);
      return { locationsInserted, notificationsInserted };
    },

    async listDevices() {
      const { data, error } = await client
        .from("device_overview")
        .select("*")
        .order("last_seen_at", { ascending: false })
        .order("device_id", { ascending: true });
      if (error) throw error;
      return (data ?? []).map((row) => ({
        device_id: row.device_id,
        display_name: row.display_name || row.device_id,
        created_at: row.created_at,
        last_seen_at: row.last_seen_at,
        locations: Number(row.locations ?? 0),
        notifications: Number(row.notifications ?? 0),
        latest_location:
          row.ll_id === null || row.ll_id === undefined
            ? null
            : {
                id: row.ll_id,
                ts: row.ll_ts,
                lat: row.ll_lat,
                lon: row.ll_lon,
                accuracy: row.ll_accuracy,
                altitude: row.ll_altitude,
                speed: row.ll_speed,
                provider: row.ll_provider,
              },
      }));
    },

    async deviceExists(deviceId) {
      const { data, error } = await client
        .from("devices")
        .select("device_id")
        .eq("device_id", deviceId)
        .maybeSingle();
      if (error) throw error;
      return data !== null && data !== undefined;
    },

    async deviceLocations(deviceId, limit) {
      const { data, error } = await client
        .from("locations")
        .select("id, ts, lat, lon, accuracy, altitude, speed, provider")
        .eq("device_id", deviceId)
        .order("ts", { ascending: false, nullsFirst: false })
        .order("id", { ascending: false })
        .limit(limit);
      if (error) throw error;
      return (data ?? []).reverse();
    },

    async deviceNotifications(deviceId, limit) {
      const { data, error } = await client
        .from("notifications")
        .select(
          'id, "key", package_name, app_label, title, "text", big_text, text_lines, sub_text, category, post_time, logged_at, ongoing, received_at'
        )
        .eq("device_id", deviceId)
        .order("post_time", { ascending: false, nullsFirst: false })
        .order("id", { ascending: false })
        .limit(limit);
      if (error) throw error;
      return (data ?? []).map((row) => ({
        id: row.id,
        key: row.key,
        package: row.package_name,
        app_label: row.app_label,
        title: row.title,
        text: row.text,
        big_text: row.big_text,
        text_lines: row.text_lines,
        sub_text: row.sub_text,
        category: row.category,
        post_time: row.post_time,
        logged_at: row.logged_at,
        ongoing: Boolean(row.ongoing),
        received_at: row.received_at,
      }));
    },
  };
}
