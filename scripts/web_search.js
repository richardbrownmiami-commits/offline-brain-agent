// web_search: answers sentences the user routed to the web ("that's a web question", "web search ...").
// Uses DuckDuckGo Instant Answers, then Wikipedia search as a fallback. GET only, needs network.
function clean(s) {
  return String(s || '').replace(/<[^>]+>/g, '').replace(/&quot;/g, '"').replace(/&amp;/g, '&').replace(/&#39;/g, "'").replace(/\s+/g, ' ').trim();
}

function query(input) {
  return input.text
    .replace(/^\s*(please\s+)?(web search|search the web for|search online for|look up online|google)\s+/i, '')
    .replace(/[?!.]+\s*$/, '')
    .trim();
}

function answer(input) {
  var q = query(input);
  if (!q) return { handled: false };
  var ddg = JSON.parse(brain.fetch('https://api.duckduckgo.com/?format=json&no_html=1&skip_disambig=1&q=' + encodeURIComponent(q)));
  var text = clean(ddg.Answer) || clean(ddg.AbstractText) || clean(ddg.Definition);
  var source = ddg.AbstractURL || ddg.DefinitionURL || '';
  if (!text && ddg.RelatedTopics && ddg.RelatedTopics.length && ddg.RelatedTopics[0].Text) {
    text = clean(ddg.RelatedTopics[0].Text);
    source = ddg.RelatedTopics[0].FirstURL || source;
  }
  if (!text) {
    var wiki = JSON.parse(brain.fetch('https://en.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=3&srsearch=' + encodeURIComponent(q)));
    var hits = (wiki.query && wiki.query.search) || [];
    if (hits.length) {
      text = hits.map(function (h) { return '• ' + h.title + ': ' + clean(h.snippet); }).join('\n');
      source = 'https://en.wikipedia.org/wiki/' + encodeURIComponent(hits[0].title.replace(/ /g, '_'));
    }
  }
  if (!text) return { handled: false };
  if (text.length > 1200) text = text.slice(0, 1200) + '…';
  return { text: text + (source ? '\nSource: ' + source : ''), filter: 'web search for "' + q + '"' };
}
