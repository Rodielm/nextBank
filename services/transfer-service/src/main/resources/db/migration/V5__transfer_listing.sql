-- Listing "my transfers" newest first: the keyset (created_at, id) of one initiator
create index transfer_initiator_listing_idx on transfer (initiated_by, created_at desc, id desc);
create index transfer_listing_idx on transfer (created_at desc, id desc);
