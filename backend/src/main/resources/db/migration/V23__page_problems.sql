-- A page of the shop that failed is a problem too: in a shopper's browser, or while the server made the page. The
-- page tells the server of it; only the name of the failure, the pattern of the page and places in the files of the
-- shop are kept as they came, and its words are blanked out like any other.
alter table problem
  drop constraint problem_kind_check,
  add constraint problem_kind_check check (kind in ('failure', 'slow', 'check', 'test', 'page'));
