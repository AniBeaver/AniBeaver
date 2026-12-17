-- AniBeaver beta2 (0.3.0), source 71bd942bba40832f9f876facd765fa9057ed0659.
-- Desktop Room schema from the shipped Windows installer (EXE -> MSI -> Data.cab -> application JAR).
-- AniBeaver-0.3.0.exe SHA-256: bde90702b8da5e7bdadb717c99724f95936cfb9b128ee7f1ebc5b4efef4cb6b3
-- javap -c on the generated AppDatabase_Impl RoomOpenDelegate: createAllTables and constructor version.
CREATE TABLE IF NOT EXISTS `AnimeEntryEntity` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `animeName` TEXT NOT NULL, `releaseYear` TEXT NOT NULL, `description` TEXT NOT NULL, `rating` REAL NOT NULL, `status` INTEGER NOT NULL, `releasingEvery` INTEGER NOT NULL, `coverArtSource` TEXT NOT NULL, `coverArtLocalPath` TEXT NOT NULL, `bannerArtSource` TEXT NOT NULL, `bannerArtLocalPath` TEXT NOT NULL, `studioTagIds` TEXT NOT NULL, `authorTagIds` TEXT NOT NULL, `genreTagIds` TEXT NOT NULL, `episodesTotal` INTEGER NOT NULL, `episodesProgress` INTEGER NOT NULL, `rewatches` INTEGER NOT NULL, `type` INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS `TagEntity` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `color` TEXT NOT NULL, `type` TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS `EntryTagEntity` (`entryId` INTEGER NOT NULL, `tagId` INTEGER NOT NULL, PRIMARY KEY(`entryId`, `tagId`), FOREIGN KEY(`entryId`) REFERENCES `AnimeEntryEntity`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`tagId`) REFERENCES `TagEntity`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE );
CREATE INDEX IF NOT EXISTS `index_EntryTagEntity_entryId` ON `EntryTagEntity` (`entryId`);
CREATE INDEX IF NOT EXISTS `index_EntryTagEntity_tagId` ON `EntryTagEntity` (`tagId`);
CREATE TABLE IF NOT EXISTS `ReferenceEntity` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `entryId` INTEGER NOT NULL, `note` TEXT NOT NULL, `anilistId` TEXT NOT NULL, `name` TEXT NOT NULL, `orderIndex` INTEGER NOT NULL, `isPriority` INTEGER NOT NULL, FOREIGN KEY(`entryId`) REFERENCES `AnimeEntryEntity`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE );
CREATE INDEX IF NOT EXISTS `index_ReferenceEntity_entryId` ON `ReferenceEntity` (`entryId`);
CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT);
INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '7f90cb5ca9cc3eaaa0379123fcb1b232');
PRAGMA user_version = 8;
