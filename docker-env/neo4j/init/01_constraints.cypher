CREATE CONSTRAINT wallet_address_unique IF NOT EXISTS
FOR (wallet:Wallet) REQUIRE wallet.address IS UNIQUE;

CREATE CONSTRAINT transfer_tx_hash_unique IF NOT EXISTS
FOR ()-[transfer:TRANSFER]-() REQUIRE transfer.txHash IS UNIQUE;
