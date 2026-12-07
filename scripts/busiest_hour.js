// busiest_hour: "what time do I get the most notifications", "which day do I get most calls".
// The built-in engine answers "most" with a sender; this handler answers with an hour or weekday.
function answer(input) {
  var words = input.words;
  var byDay = words.indexOf('day') >= 0 || words.indexOf('weekday') >= 0;
  var where = {};
  var filters = [];
  input.values.forEach(function (v) {
    if (v.dataset === 'events' && (v.column === 'app' || v.column === 'sender' || v.column === 'source')) {
      where[v.column] = v.value;
      filters.push(v.column + ' = ' + v.value);
    }
  });
  if (!where.source) {
    if (input.concepts.indexOf('calls') >= 0) where.source = 'Calls';
    else if (input.concepts.indexOf('sms') >= 0) where.source = 'Messages/SMS';
    if (where.source) filters.push('source = ' + where.source);
  }
  var q = { dataset: 'events', groupBy: byDay ? 'weekday' : 'hour', limit: 3, where: where };
  if (input.time) { q.from = input.time.from; q.to = input.time.to; }
  var r = brain.query(q);
  var range = input.time ? input.time.label : 'all saved history';
  var unit = byDay ? 'day' : 'hour';
  filters.push('group by ' + unit);
  filters.push('time = ' + range);
  if (!r.groups.length) return { text: 'Nothing matched (' + range + ').', filter: filters.join(', ') };
  var top = r.groups[0];
  var text = 'Your busiest ' + unit + ' is ' + top.value + ' with ' + top.count + ' item' + (top.count === 1 ? '' : 's') + ' (' + range + ').';
  if (r.groups.length > 1) {
    text += ' Next: ' + r.groups.slice(1).map(function (g) { return g.value + ' (' + g.count + ')'; }).join(', ') + '.';
  }
  return { text: text, filter: filters.join(', ') };
}
