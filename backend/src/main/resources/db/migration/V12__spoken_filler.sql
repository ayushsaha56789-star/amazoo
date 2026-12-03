-- Words people say aloud around what they want: "I wanted some kitchen objects". They mean nothing to the search, so
-- they are skipped quietly instead of being said back as not understood.
insert into search_word (kind, value, label, words) values
  ('skip', '', '', array['wanted', 'wanting', 'needed', 'needing', 'looked', 'showing', 'see', 'object', 'objects',
    'kindly', 'hello', 'hi', 'hey']);
