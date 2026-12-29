// The rules for re-frame names, over the keywords and namespaces that clj-kondo found.
import { brickOf } from './clj-analysis.mjs';

const KINDS = {
  'reg-event-db': 'event', 'reg-event-fx': 'event', 'reg-event-ctx': 'event',
  'reg-sub': 'subscription', 'reg-sub-raw': 'subscription',
  'reg-fx': 'effect', 'reg-cofx': 'coeffect',
};
const kindOf = k => KINDS[k.reg?.replace('re-frame.core/', '')];
const name = k => `:${k.ns ? `${k.ns}/` : ''}${k.name}`;
const at = k => `${k.filename}:${k.row}:${k.col}`;

/** Whether `text` names `keyword`, and not only a longer name that starts with it. */
const mentions = (text, keyword) => new RegExp(
  `(?<![:\\w])${keyword.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}(?![\\w*+!?<>=/'-]|\\.\\w)`).test(text);

/** One line for each name that is used and not registered. */
function unregistered(keywords, kind, reference) {
  const known = new Set(keywords.filter(k => kindOf(k) === kind).map(name));
  if (!known.size) throw new Error(`clj-kondo found no ${kind} registrations at all`);
  return keywords
    .filter(k => k.context?.['re-frame.core']?.[reference] && !known.has(name(k)))
    .map(k => `${at(k)}: ${kind} ${name(k)} is not registered`);
}

/**
 * One line for each finding, none when all names keep the rules:
 * - a dispatched event or a read subscription is registered;
 * - an event, effect, coeffect or subscription is registered in one place;
 * - a name after a brick (`:athens.features.x/y`) is registered in that brick,
 *   and nothing outside the brick names it;
 * - a plain name that a brick registers and code outside the brick uses is in the
 *   docstring of the brick's `core`.
 */
export function findings({ keywords, namespaces }) {
  // A .cljc file is read once for each platform: one place, listed twice.
  const places = [...new Map(keywords.map(k => [`${at(k)} ${name(k)} ${k.reg}`, k])).values()];
  const found = [...unregistered(places, 'event', 'event-ref'),
    ...unregistered(places, 'subscription', 'subscription-ref')];

  const registered = new Map();
  for (const k of places) {
    if (!kindOf(k)) continue;
    const id = `${kindOf(k)} ${name(k)}`;
    registered.set(id, [...(registered.get(id) ?? []), k]);
  }
  const uses = new Map();
  for (const k of places.filter(k => !k.reg)) uses.set(name(k), [...(uses.get(name(k)) ?? []), k]);
  const docs = new Map(namespaces.map(n => [n.name, n.doc ?? '']));

  const outsideBrickName = new Set();
  for (const [id, [first, ...more]] of registered) {
    for (const k of more) found.push(`${at(k)}: ${id} is registered at ${at(first)} too`);
    const named = brickOf(first.ns ?? '');
    for (const k of [first, ...more]) {
      const home = brickOf(k.from);
      if (named) {
        if (home !== named) found.push(`${at(k)}: ${id} is registered outside ${named}`);
      } else if (home && (uses.get(name(k)) ?? []).some(u => brickOf(u.from) !== home)
                 && !mentions(docs.get(`${home}.core`) ?? '', name(k))) {
        found.push(`${at(k)}: ${id} is used outside ${home}, and the docstring of ${home}.core does not name it`);
      }
    }
    if (named) {
      for (const u of uses.get(name(first)) ?? []) {
        // An event and a subscription may share a name: one line for the use.
        const line = `${at(u)}: ${name(u)} belongs to ${named}, and only ${named} names it`;
        if (brickOf(u.from) !== named) outsideBrickName.add(line);
      }
    }
  }
  return [...found, ...outsideBrickName];
}
