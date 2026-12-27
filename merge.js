// Shared sync logic for TaskPocket. Must behave exactly like ~/.local/bin/tsync.
// Per task (by uuid), compared with the state of the last sync ("base"):
//   only one side changed -> take it; both changed -> newer "modified" wins.
(function (root) {
  const IGNORE = new Set(["modified"]);
  const DROP = new Set(["id", "urgency"]);

  function sortKeys(v) {
    if (Array.isArray(v)) return v.map(sortKeys);
    if (v && typeof v === "object") {
      const o = {};
      for (const k of Object.keys(v).sort()) o[k] = sortKeys(v[k]);
      return o;
    }
    return v;
  }
  const same = (a, b) => JSON.stringify(sortKeys(a)) === JSON.stringify(sortKeys(b));

  function content(t) {
    if (!t) return null;
    const o = {};
    for (const k of Object.keys(t)) if (!IGNORE.has(k)) o[k] = t[k];
    return o;
  }
  function clean(t) {
    const o = {};
    for (const k of Object.keys(t)) if (!DROP.has(k)) o[k] = t[k];
    return o;
  }

  function merge(local, remote, base) {
    const merged = {};
    const ids = new Set([...Object.keys(local), ...Object.keys(remote)]);
    for (const u of ids) {
      const L = local[u], R = remote[u], B = base[u];
      if (!R) merged[u] = L;
      else if (!L) merged[u] = R;
      else if (same(content(L), content(R)))
        merged[u] = (R.modified || "") >= (L.modified || "") ? R : L;
      else {
        const lCh = !same(content(L), content(B));
        const rCh = !same(content(R), content(B));
        merged[u] = rCh && (!lCh || (R.modified || "") > (L.modified || "")) ? R : L;
      }
    }
    return merged;
  }

  // Same bytes as tsync's json.dump(indent=1, sort_keys=True) + "\n", sorted by (entry, uuid)
  function serialize(tasks) {
    const list = Object.values(tasks).sort((a, b) =>
      (a.entry || "") < (b.entry || "") ? -1 : (a.entry || "") > (b.entry || "") ? 1 :
      a.uuid < b.uuid ? -1 : a.uuid > b.uuid ? 1 : 0);
    return JSON.stringify(sortKeys(list), null, 1) + "\n";
  }
  const toMap = (list) => Object.fromEntries(list.map((t) => [t.uuid, clean(t)]));

  const api = { merge, serialize, toMap, same, clean };
  if (typeof module !== "undefined") module.exports = api;
  else root.TPMerge = api;
})(this);
