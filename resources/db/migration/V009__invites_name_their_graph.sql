-- An invite without a graph was one to the first graph. Each invite now says which graph it is for.
UPDATE invites SET graph_uid = 'first' WHERE graph_uid IS NULL;
