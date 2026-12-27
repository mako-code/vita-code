/** The app's name at Android. Builds for trying things out have an ending of their own. */
export const Package = "dev.mako.vita.code";

/**
 * What a phone needs to take part in this relay's Firebase project, from the `google-services.json` of that project.
 * All of it is public: it names the project and lets nobody send. Whatever else is in the file stays out, such as
 * other apps of the same project. Null when the app is not in it.
 */
export function appFrom(file) {
  const { project_info: info, client } = file ?? {};
  const apps = Object.fromEntries(
    (Array.isArray(client) ? client : []).map((one) => [one?.client_info?.android_client_info?.package_name, { id: one?.client_info?.mobilesdk_app_id, key: one?.api_key?.[0]?.current_key }]),
  );
  return checked({ project: info?.project_id, sender: info?.project_number, apps });
}

/** Only what looks like one of the public values gets through, so that a secret put here by mistake is never handed out. */
export function checked(app) {
  const { project, sender, apps } = app ?? {};
  if (!matches(project, /^[a-z0-9][a-z0-9.:-]{2,62}$/) || !matches(sender, /^\d{4,20}$/)) return null;
  const ours = Object.entries(apps ?? {})
    .filter(([name, app]) => (name === Package || name.startsWith(`${Package}.`)) && matches(app?.id, /^1:\d{4,20}:android:[0-9a-f]{6,64}$/) && matches(app?.key, /^AIza[\w-]{35}$/))
    .map(([name, { id, key }]) => [name, { id, key }]);
  return ours.length > 0 ? { project, sender, apps: Object.fromEntries(ours) } : null;
}

const matches = (value, pattern) => typeof value === "string" && pattern.test(value);
