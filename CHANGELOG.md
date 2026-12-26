# Changelog

Notable changes to Mcraft Voice Chat are documented here.

The format is based on Keep a Changelog and the project follows Semantic Versioning.

## [0.1.1](https://github.com/centralmacatuba/mcraft-voice-chat/compare/v0.1.0...v0.1.1) (2026-12-26)


### Bug Fixes

* **ci:** authenticate Hangar lookup and add Hangar-only recovery dispatch ([b8fe118](https://github.com/centralmacatuba/mcraft-voice-chat/commit/b8fe118d2faec57c3673d411a97bb9d4a86daf39))
* **ci:** disable Actions cache in publish workflow ([f752c06](https://github.com/centralmacatuba/mcraft-voice-chat/commit/f752c06b16d3441c08807cc64cfaae7a35b8ed2f))
* **ci:** trim Hangar token and surface authentication error ([36cefcb](https://github.com/centralmacatuba/mcraft-voice-chat/commit/36cefcb6a5c38678ab84c1a6ebb5180c0535e9fb))

## 0.1.0 (2026-12-26)


### Features

* **access-control:** extend provider contract with audit reason ([313adfb](https://github.com/centralmacatuba/mcraft-voice-chat/commit/313adfb7e592e7511eca58a7a142419d107f5bd7))
* **access-control:** include auditable permission reasons ([1ec5022](https://github.com/centralmacatuba/mcraft-voice-chat/commit/1ec50229fc5898cadbe6da203cc54a715ef739c1))
* **access-control:** send reason with permission updates ([b1f6f4d](https://github.com/centralmacatuba/mcraft-voice-chat/commit/b1f6f4d7fe4a4eaaae056cc185a95510687fc6b8))
* add authenticated access-control HTTP client ([e9095bb](https://github.com/centralmacatuba/mcraft-voice-chat/commit/e9095bb864d50f594d50931be51830c33c66d4fd))
* add explicit local loopback websocket opt-in ([93f44d5](https://github.com/centralmacatuba/mcraft-voice-chat/commit/93f44d5e28003c55c6a5cdb2222e4ce79bb9e1c9))
* configure remote permission polling interval ([1f28c34](https://github.com/centralmacatuba/mcraft-voice-chat/commit/1f28c34ef44ef03b0fa4ae326a81b79870aecb72))
* configure remote voice admission endpoint ([1b2f166](https://github.com/centralmacatuba/mcraft-voice-chat/commit/1b2f166407beee2229a9b39cf76fbe67c19622e8))
* define remote permission access provider ([9f74bf9](https://github.com/centralmacatuba/mcraft-voice-chat/commit/9f74bf9ae3e22f7945655da93e022ab9be489348))
* **http:** expose token request lifecycle shutdown ([9083840](https://github.com/centralmacatuba/mcraft-voice-chat/commit/908384005bbf2cfb38701d40f3d9e7754d2ddabc))
* initial Paper voice chat plugin implementation ([4122d0f](https://github.com/centralmacatuba/mcraft-voice-chat/commit/4122d0fff57dc81abf1d5d08d5e76b45eea93f17))
* **moderation:** add revisioned idempotent mutation contract ([ab8eb91](https://github.com/centralmacatuba/mcraft-voice-chat/commit/ab8eb9154b9db0eba637efb61acea5619759fdd6))
* **moderation:** allocate stable operation revisions ([0d847d6](https://github.com/centralmacatuba/mcraft-voice-chat/commit/0d847d68196722f308ad79b0b9160ac4a2f95cd0))
* **moderation:** persist and replay pending moderation operations ([da73e1f](https://github.com/centralmacatuba/mcraft-voice-chat/commit/da73e1fccf22056c77e7e15c97b95dac37c4049f))
* **moderation:** persist per-player mutation revisions ([6472e82](https://github.com/centralmacatuba/mcraft-voice-chat/commit/6472e820bf7201ffe662ffeb17e0c8b7a4e28fb9))
* **moderation:** send revision and idempotency key ([9a291f7](https://github.com/centralmacatuba/mcraft-voice-chat/commit/9a291f7fb21883f139c5e7e886b2e630ed647314))
* publish Mcraft Voice Chat to Hangar and Modrinth ([00e0ec9](https://github.com/centralmacatuba/mcraft-voice-chat/commit/00e0ec9036088007d676accddd1f5168b98564d2))
* report remote voice revocation configuration ([847200b](https://github.com/centralmacatuba/mcraft-voice-chat/commit/847200b2bcae346cb2291d3f126f5d9d24b6928d))
* synchronize remote voice admission on permission changes ([0ccc7e9](https://github.com/centralmacatuba/mcraft-voice-chat/commit/0ccc7e9296a5dcc80d7aed197e4671d0376b36e8))
* wire remote access-control provider into plugin ([247b566](https://github.com/centralmacatuba/mcraft-voice-chat/commit/247b56613552d0e18a3eee24592f65bb19f77695))


### Bug Fixes

* **access:** back off repeated permission revocation retries ([45bb49e](https://github.com/centralmacatuba/mcraft-voice-chat/commit/45bb49ebb161adbff9514c76173e02bc1345133f))
* **access:** block grants until recovered denials are acknowledged ([9b457db](https://github.com/centralmacatuba/mcraft-voice-chat/commit/9b457db341ed45701d2da9ad6d08e68d63a7f659))
* **access:** discard superseded recovered denial retries ([a230cdc](https://github.com/centralmacatuba/mcraft-voice-chat/commit/a230cdc78655515f74e66f2d1974d7f94c5c7598))
* **access:** gate sessions on recovered denials and moderation ([d429319](https://github.com/centralmacatuba/mcraft-voice-chat/commit/d4293196e9c3d51b6cf2b45f33c0f2656e3501b5))
* **access:** reconcile persisted grants before token-service startup checks ([5e0aa14](https://github.com/centralmacatuba/mcraft-voice-chat/commit/5e0aa1482eb88d3b9e5d96d4cdd86e1011d08548))
* **access:** release recovery gate after confirmed denial ([49b8328](https://github.com/centralmacatuba/mcraft-voice-chat/commit/49b8328d3eec7854226c2f9aa9ace4cbad291f01))
* **access:** retry failed denials despite stale grant mirrors ([940325b](https://github.com/centralmacatuba/mcraft-voice-chat/commit/940325b2be3f811cc3affc425d6f431f9605c9c1))
* address CodeRabbit review findings ([dc6c711](https://github.com/centralmacatuba/mcraft-voice-chat/commit/dc6c71110c4abe95676c3b957f75d6de68817517))
* attach audit POMs to detached Gradle configuration ([aad5e81](https://github.com/centralmacatuba/mcraft-voice-chat/commit/aad5e81a95a874691356705259cfb8eaffd67ee8))
* bound proximity payloads and persist mute mirror safely ([e5e1a52](https://github.com/centralmacatuba/mcraft-voice-chat/commit/e5e1a524ed0056a831f2123b856099c377576e2d))
* bound proximity scheduler interval ([6b58bd0](https://github.com/centralmacatuba/mcraft-voice-chat/commit/6b58bd07f08f54e53a4c7bda177a6fa0ff4649ef))
* **build:** track plugin version and package license ([ad3ee3e](https://github.com/centralmacatuba/mcraft-voice-chat/commit/ad3ee3e1b79d4c357761a4348688fa1c4a1983a5))
* **build:** use Windows line endings for Gradle wrapper ([f3331f4](https://github.com/centralmacatuba/mcraft-voice-chat/commit/f3331f413e8db080384b4e10604ad6e14ba4b31b))
* cache the bounded proximity payload ([5d71605](https://github.com/centralmacatuba/mcraft-voice-chat/commit/5d716055c2ec961036ebbdb30b5647f16d28d41c))
* **ci:** harden release workflow credentials and cache ([2364677](https://github.com/centralmacatuba/mcraft-voice-chat/commit/23646775af79a3bf58c2c9faba24b8f6cf9d3857))
* **ci:** run secret-bearing dependency audits only on trusted events ([bc2990c](https://github.com/centralmacatuba/mcraft-voice-chat/commit/bc2990c34cddfbdad8be97057e5ec7cc73a82e96))
* **ci:** write NVD API key with a newline ([ac9ccfe](https://github.com/centralmacatuba/mcraft-voice-chat/commit/ac9ccfee4993cc032c7498791972943e4564a866))
* clarify insecure LiveKit URL rejection message ([c4f59c1](https://github.com/centralmacatuba/mcraft-voice-chat/commit/c4f59c1a25f5da6f0a37f59c68d94ce03487b0f7))
* clear revocation cooldown when scheduled retry fires ([74dcb7a](https://github.com/centralmacatuba/mcraft-voice-chat/commit/74dcb7a8428707229ec584b94b1934491bb71511))
* **concurrency:** capture Bukkit config before queued moderation ([470856d](https://github.com/centralmacatuba/mcraft-voice-chat/commit/470856d805dae0a3a0a41e1928c4692bc656bce4))
* correct moderation scope key test compilation ([59bc664](https://github.com/centralmacatuba/mcraft-voice-chat/commit/59bc66438be459acc81ecfc799df34aba4424f74))
* **deps:** constrain Guava to patched release ([92f1832](https://github.com/centralmacatuba/mcraft-voice-chat/commit/92f1832167cc315034106f73295188d720d504b1))
* **deps:** require patched Guava for Paper and tests ([83d32dd](https://github.com/centralmacatuba/mcraft-voice-chat/commit/83d32ddb77c896ca8d7c92062386cb40f9baa8ab))
* enforce token lifetime relative to nbf ([36c3306](https://github.com/centralmacatuba/mcraft-voice-chat/commit/36c330618c6db4ac55522c282512067ca15c6912))
* fail closed on incomplete access control and preserve recovery ([38323f8](https://github.com/centralmacatuba/mcraft-voice-chat/commit/38323f8e3af84371a3650da5239526d486778777))
* fail startup on invalid access-control endpoint ([75dc7f1](https://github.com/centralmacatuba/mcraft-voice-chat/commit/75dc7f11f2782af6e75573c4c5f2276379b415ab))
* handle synchronous access provider failures safely ([49099a6](https://github.com/centralmacatuba/mcraft-voice-chat/commit/49099a6686d6b359887e2d307ba07dea77a69b66))
* harden durable access recovery and state loading ([7c0b1e2](https://github.com/centralmacatuba/mcraft-voice-chat/commit/7c0b1e2c8bc8b37082f8fdda0c3da526549a91b8))
* honor deprecated lifetime key and validate mute mirror before completion ([c0f31fe](https://github.com/centralmacatuba/mcraft-voice-chat/commit/c0f31fe65f2c916fff962b69ecfbdd7e3ce96b45))
* **http:** add bounded cancellable response subscriber ([9639277](https://github.com/centralmacatuba/mcraft-voice-chat/commit/96392776ab25b559ae8c16b29da655ebc0372f2a))
* **http:** avoid cancelling completed response exchanges ([66d88f4](https://github.com/centralmacatuba/mcraft-voice-chat/commit/66d88f41fe0e74601de258c479ea96c2f360f9c4))
* **http:** bind response deadlines to plugin lifecycle ([b455f32](https://github.com/centralmacatuba/mcraft-voice-chat/commit/b455f3234dae646db82885a68a80061614ce561a))
* **http:** enforce total token response deadline ([b49140a](https://github.com/centralmacatuba/mcraft-voice-chat/commit/b49140a2bf574118535c6a26d3ded05ae2c0edc3))
* **http:** synchronize deadline registration with shutdown ([3e7456a](https://github.com/centralmacatuba/mcraft-voice-chat/commit/3e7456aaafd270d26b790bd93e2201c9f5dcbc32))
* import list for persisted mute state ([d311da6](https://github.com/centralmacatuba/mcraft-voice-chat/commit/d311da6d6865ffefd9cbe166d8eac6dcd17cb3e7))
* isolate queue completion from caller cancellation ([572674f](https://github.com/centralmacatuba/mcraft-voice-chat/commit/572674fd9d09100afea35913245be1b0da70a31b))
* key moderation retry state by scope ([205bb5e](https://github.com/centralmacatuba/mcraft-voice-chat/commit/205bb5efcd6c99a27df811a0d8d940811064f2c8))
* **lifecycle:** announce voice channel and stop HTTP timer ([4a40b38](https://github.com/centralmacatuba/mcraft-voice-chat/commit/4a40b38d2cfb91121c7c6060f404d85a113e15c2))
* make access scope marker keys collision-safe ([7ce3d59](https://github.com/centralmacatuba/mcraft-voice-chat/commit/7ce3d59bab56e21ebe3dad6732c27bd4998f9c81))
* **moderation:** apply local deny before remote mute dispatch ([331b0ff](https://github.com/centralmacatuba/mcraft-voice-chat/commit/331b0ffe9f8ba1c3eb20f0113fb218ccccfb2a6a))
* **moderation:** avoid requesting tokens during pending mutations ([5c37318](https://github.com/centralmacatuba/mcraft-voice-chat/commit/5c37318a423f50d61a9d7546de062a2edc6a19e2))
* **moderation:** ignore retries for superseded operations ([6079e2d](https://github.com/centralmacatuba/mcraft-voice-chat/commit/6079e2de9e2535a74c87fc97351a3b352d3b481d))
* **moderation:** initialize provider before outbox replay ([6e82f57](https://github.com/centralmacatuba/mcraft-voice-chat/commit/6e82f579d15313576b77760d9b0f9e90088628ba))
* **moderation:** keep pending outbox entries addressable in memory ([f677a2e](https://github.com/centralmacatuba/mcraft-voice-chat/commit/f677a2ec2ac0e7e4233b529c443e3451cdda5c20))
* **moderation:** reconcile pending operations before voice startup checks ([ce3357e](https://github.com/centralmacatuba/mcraft-voice-chat/commit/ce3357e5dd3f957b5e57d9b790a21ecbe83758f8))
* **moderation:** replace prior pending outbox section safely ([c1928d2](https://github.com/centralmacatuba/mcraft-voice-chat/commit/c1928d203a555d9aad891dbc713fd4bace66c5e9))
* **moderation:** require durable revision persistence ([0e22c62](https://github.com/centralmacatuba/mcraft-voice-chat/commit/0e22c62fffaf35c32b86175df21ce9d479ea17e5))
* **moderation:** restore outbox map after failed persistence ([290c1d5](https://github.com/centralmacatuba/mcraft-voice-chat/commit/290c1d52f7a890033132f8c0475b5bee9045e1c0))
* **moderation:** restore section-backed outbox after write failure ([8503dd4](https://github.com/centralmacatuba/mcraft-voice-chat/commit/8503dd42c8c116f04e904b9868aa039e6306c8b3))
* **moderation:** retry uncertain mute and unmute operations durably ([0a768cb](https://github.com/centralmacatuba/mcraft-voice-chat/commit/0a768cb9b83875f17bd7942ba357d500e6a2efef))
* **moderation:** scope local mute mirror by server and room ([82b7375](https://github.com/centralmacatuba/mcraft-voice-chat/commit/82b7375195a2be84cbfda99fe0244a360b444d35))
* **moderation:** snapshot pending operation state safely ([94fcf0e](https://github.com/centralmacatuba/mcraft-voice-chat/commit/94fcf0e79c24f7fe35fd1df47cf916862bddea62))
* **moderation:** use unambiguous server-room scope key ([344fc0a](https://github.com/centralmacatuba/mcraft-voice-chat/commit/344fc0afab3567eea12b575d461e5a2da41488a3))
* **moderation:** validate scoped request identifiers ([39b057f](https://github.com/centralmacatuba/mcraft-voice-chat/commit/39b057f343df2d996b6c89b6f14f7deddc3e15d1))
* persist and reconcile remote voice access denials ([c7c5c86](https://github.com/centralmacatuba/mcraft-voice-chat/commit/c7c5c86a6b9e26af05ee49139108bbb4e1977800))
* persist moderation config with atomic replacement ([4192ab8](https://github.com/centralmacatuba/mcraft-voice-chat/commit/4192ab8c817caeb2d3732c54206b1efcb19655da))
* persist remote access recovery by original scope ([7c53e1c](https://github.com/centralmacatuba/mcraft-voice-chat/commit/7c53e1c040eca94c2013a48b12eb8e1a2f1fcb79))
* **persistence:** make directory sync best-effort after atomic replace ([e4efcbd](https://github.com/centralmacatuba/mcraft-voice-chat/commit/e4efcbd0efae4cd68f4a85aadac33d59c3bd07a1))
* poll voice permissions independently of proximity updates ([13a120f](https://github.com/centralmacatuba/mcraft-voice-chat/commit/13a120f2575e4d21cfc89503cde37ee601fd1cfb))
* preserve ambiguous legacy access markers safely ([2984492](https://github.com/centralmacatuba/mcraft-voice-chat/commit/298449203c7b848fbf97b76f4a976acc41d62ef3))
* preserve denial outbox while newer grants are uncertain ([f840430](https://github.com/centralmacatuba/mcraft-voice-chat/commit/f8404302d75de6e96e8a0a2e443bbc01a08c839f))
* preserve latest access intent across grant and revoke races ([d71658a](https://github.com/centralmacatuba/mcraft-voice-chat/commit/d71658ac5637321af8e8fdc1ab1c43ec96038d63))
* preserve validation for invalid HTTP timeouts ([ed58067](https://github.com/centralmacatuba/mcraft-voice-chat/commit/ed58067cc8dd5e7a1a1c4e0a582ee5924807a964))
* preserve validation for invalid HTTP timeouts ([62b7233](https://github.com/centralmacatuba/mcraft-voice-chat/commit/62b72330285c17de1c038b1be053b2647efdb4d0))
* **protocol:** correct JSON escape scanning ([f471b3a](https://github.com/centralmacatuba/mcraft-voice-chat/commit/f471b3a8fc9309f7bc0a084fec866c9dbdc5efea))
* **protocol:** enforce strict bounded JSON parsing ([faf7569](https://github.com/centralmacatuba/mcraft-voice-chat/commit/faf756901d1229ecdad9e90469a7ac1ab4485a34))
* **protocol:** honor strict Gson reader settings ([2deb6bd](https://github.com/centralmacatuba/mcraft-voice-chat/commit/2deb6bd5f2ebfd4eaa19681168f33db0891b4ffe))
* **protocol:** reject excessively nested client JSON ([dc66923](https://github.com/centralmacatuba/mcraft-voice-chat/commit/dc66923fea31a0d4ea19e65c5d513319732ceaf0))
* **proximity:** include floating-point boundary candidates ([7ec39d6](https://github.com/centralmacatuba/mcraft-voice-chat/commit/7ec39d6025eb04cd3907f7f9ae7ad742f2e127cb))
* reconcile remote voice admission state on startup ([34e54a4](https://github.com/centralmacatuba/mcraft-voice-chat/commit/34e54a4b3cb8f7781200d09302cf9c1333216b53))
* reconcile uncertain grant failures with a durable denial ([dbd7683](https://github.com/centralmacatuba/mcraft-voice-chat/commit/dbd7683be9da068e39e8d330aca64481ac140331))
* reject invalid bearer header characters ([ddd58f2](https://github.com/centralmacatuba/mcraft-voice-chat/commit/ddd58f23f49181458fd71bdffe455c9844f6d653))
* reject invalid bearer header characters ([cd3b0c3](https://github.com/centralmacatuba/mcraft-voice-chat/commit/cd3b0c346719e7c4a396be5513666fd4edf49a8b))
* release completed permission revision state safely ([6cfe2d7](https://github.com/centralmacatuba/mcraft-voice-chat/commit/6cfe2d7d6a8ef6baae481b965eff3d97a9abc097))
* **reliability:** avoid retrying permanent backend failures ([f65bd6d](https://github.com/centralmacatuba/mcraft-voice-chat/commit/f65bd6de52d75d22dbf867c79806048b91333461))
* **reliability:** avoid retrying permanent backend failures ([4ad8ac3](https://github.com/centralmacatuba/mcraft-voice-chat/commit/4ad8ac376bce7dab3171c896e79e8a45eb883855))
* **reliability:** avoid retrying permanent backend failures ([810f635](https://github.com/centralmacatuba/mcraft-voice-chat/commit/810f635d099158b682d07aa62e670bbf3d860883))
* **reliability:** avoid retrying permanent backend failures ([b08f936](https://github.com/centralmacatuba/mcraft-voice-chat/commit/b08f9366857a18a238f2363c4a9c74a95e2c3098))
* **reliability:** avoid retrying permanent backend failures ([ac07bb3](https://github.com/centralmacatuba/mcraft-voice-chat/commit/ac07bb3822046fff4eacc89d60a32691fa713bd9))
* **reliability:** classify backend HTTP retryability ([d379633](https://github.com/centralmacatuba/mcraft-voice-chat/commit/d3796331867239a3d4d88888b85f5f2116bb6fe0))
* **reliability:** fail closed on corrupt voice state and bound retries ([55c4e22](https://github.com/centralmacatuba/mcraft-voice-chat/commit/55c4e22673f2e54834c5464a461daab0833ef142))
* report latest pending moderation operation accurately ([7e63945](https://github.com/centralmacatuba/mcraft-voice-chat/commit/7e6394523fc86e0e35e6c5db321bfaf6ae96c6cc))
* report local mute persistence failures ([08ccb08](https://github.com/centralmacatuba/mcraft-voice-chat/commit/08ccb0832559d6a7108f31caaf1faf3850008abf))
* require explicit opt-in for insecure loopback LiveKit URLs ([6706bde](https://github.com/centralmacatuba/mcraft-voice-chat/commit/6706bde2e8bd8cc1b0b6e8c9af9ee7fd879d1667))
* resolve dependency graph plugin from plugin portal ([252a8bc](https://github.com/centralmacatuba/mcraft-voice-chat/commit/252a8bcd332d033e5803f0ee7d7a5947c5a41a46))
* restore string quotes in corrupt-state messages ([f6adfe3](https://github.com/centralmacatuba/mcraft-voice-chat/commit/f6adfe306df6dfd0d759ce14e359db1933163d84))
* retry config after client channel registration ([a59c729](https://github.com/centralmacatuba/mcraft-voice-chat/commit/a59c72990f6f0bf773f65c0e85ab79fe3c4376db))
* retry failed remote admission revocations after player quit ([68a8714](https://github.com/centralmacatuba/mcraft-voice-chat/commit/68a87147364c750bf7a658a18d7128f7d4053d51))
* retry remote revocation when revision persistence fails ([fe9baa0](https://github.com/centralmacatuba/mcraft-voice-chat/commit/fe9baa088bedc5453dc80cd233a894dd51f3f21a))
* revoke remote voice admission when a player quits ([13f2046](https://github.com/centralmacatuba/mcraft-voice-chat/commit/13f2046e27055cab52fe9955e1a8a10863c917e9))
* schedule permission retry after cooldown boundary ([d0fbd07](https://github.com/centralmacatuba/mcraft-voice-chat/commit/d0fbd07167915051981d3b1062df322c25825c92))
* scope durable moderation outbox by server and room ([826738e](https://github.com/centralmacatuba/mcraft-voice-chat/commit/826738e3ecc89aa439423d18a7c5a0dc33e93e1a))
* **security:** fail closed on corrupt mute mirror and rename lifetime key ([ed094bb](https://github.com/centralmacatuba/mcraft-voice-chat/commit/ed094bbebc2618117cc3046096e1a48935ce7684))
* **security:** keep NVD API key out of pull request builds ([b3c5004](https://github.com/centralmacatuba/mcraft-voice-chat/commit/b3c5004d50b4570ffbd50bbca79c9ef3df7e8a28))
* **security:** recheck voice permission before token delivery ([821c12d](https://github.com/centralmacatuba/mcraft-voice-chat/commit/821c12d4ad7591113c18ef0d1a3be3369b903c75))
* **security:** restrict voice status and LiveKit grants ([0faa31b](https://github.com/centralmacatuba/mcraft-voice-chat/commit/0faa31b1ac94e92f25eef1ff133c1998870811bd))
* treat in-flight permission updates as unknown remote state ([6466998](https://github.com/centralmacatuba/mcraft-voice-chat/commit/64669985e565ae3682fa4318801d88a0823a62f8))
* use fresh-revision recovery for legacy access markers ([b73035a](https://github.com/centralmacatuba/mcraft-voice-chat/commit/b73035a84be5db05f252ac47e44190d965504e38))
* validate backend bearer credentials before HTTP use ([4f80fe4](https://github.com/centralmacatuba/mcraft-voice-chat/commit/4f80fe4b78c21ca51da75b14fc43ff620d287f34))
* validate bearer tokens and LiveKit ports safely ([58590b6](https://github.com/centralmacatuba/mcraft-voice-chat/commit/58590b64945052602e561824f012ee8af2820d8e))
* validate plugin portal checksum candidates ([da69420](https://github.com/centralmacatuba/mcraft-voice-chat/commit/da69420a45c192f377337aa0395ff5c10ab097c3))
* verify dependency graph plugin checksum ([5b2da7f](https://github.com/centralmacatuba/mcraft-voice-chat/commit/5b2da7ff5c4a3d1719255036c17b3e2096a8afd0))
* wire injected clock into JWT validation ([b265b4e](https://github.com/centralmacatuba/mcraft-voice-chat/commit/b265b4e578c2575a019ad5541149bbb7bbc79ae1))


### Performance Improvements

* add spatial grid for proximity lookups ([828ea07](https://github.com/centralmacatuba/mcraft-voice-chat/commit/828ea079aaaec35d4fc9067f5a2024134d721851))
* index proximity candidates by spatial cell ([a257de5](https://github.com/centralmacatuba/mcraft-voice-chat/commit/a257de5cf76d59745694013304c7bdfe502d50ad))
* prioritize nearest players in bounded proximity updates ([c787b69](https://github.com/centralmacatuba/mcraft-voice-chat/commit/c787b69e800d65ce3f828ba80c67a264187e063a))
* **proximity:** retain only nearest eligible speakers ([5f2ede1](https://github.com/centralmacatuba/mcraft-voice-chat/commit/5f2ede16721aff8a43dac7c2c67e8a386d3b304f))
* **proximity:** stop building payload at participant cap ([bd47f2d](https://github.com/centralmacatuba/mcraft-voice-chat/commit/bd47f2df9f7bf49c1d2935faa8a0db54bdabb5ef))


### Reverts

* **ci:** keep dependency verification strict in CI ([f6113dc](https://github.com/centralmacatuba/mcraft-voice-chat/commit/f6113dcbb130df07066dbe1c7aae3ad65ca49a4b))
* **ci:** remove temporary dependency metadata workflow ([576e3fb](https://github.com/centralmacatuba/mcraft-voice-chat/commit/576e3fbaae709912507102b0b3ac2ed7604d34e4))
* **deps:** defer Guava bump until checksums are verified ([1d08524](https://github.com/centralmacatuba/mcraft-voice-chat/commit/1d08524641e481f4e7cd384eede14323e9796f0d))
* **deps:** keep verified Guava graph until checksums are regenerated ([7468b41](https://github.com/centralmacatuba/mcraft-voice-chat/commit/7468b41b9b12d5612757985d7823af18e1702712))


### Miscellaneous Chores

* release 0.1.0 ([c74468c](https://github.com/centralmacatuba/mcraft-voice-chat/commit/c74468c73e2c4f74f1d15312510125304b4579f6))

## [Unreleased]

## [0.1.0] - Experimental pre-release (unreleased)

First experimental pre-release. Real bidirectional WebRTC audio and complete proximity behavior were validated end to end on Paper 1.21.11 with the upstream Minecraft Web Client (`zardoy/minecraft-web-client` at `a781948`, `customChannels: true`) and self-hosted LiveKit v1.14.0 (evidence in issue #7). Not production-approved: mute/unmute on an active track, revocation/regrant with RTP restoration, reconnection with audio, pending-token discard, world isolation, and LiveKit Cloud remain unvalidated; a contract-compatible backend operated by the server owner is required (token issuance at minimum; moderation and access control are optional integrations); the single shared LiveKit room (`canSubscribe=true`) makes proximity a client-side subscription control, not a privacy boundary; performance on the test VM stayed at 19.2–19.7 TPS with 50 concurrent voice sessions in stationary scenarios and degraded to 17.8 TPS under the 50-player moving workload, with no 100/200-session support claim (issue #8).

### Added
- Configurable HTTPS access-control provider for revisioned Paper permission-source synchronization and remote participant revocation requests.
- Durable per-player access-control revisions and denial outbox; token provisioning waits for permission grants to be acknowledged, while permission loss, player quit, plugin shutdown, or restart recovery sends higher-revision remote denials.
- Independent permission polling (default 20 ticks, clamped to 1..200) so revocation detection is not tied to proximity update frequency.
- Automated access-control HTTP contract and permission-race tests.
- Deterministic spatial-index scale and correctness regression tests for 10,000 sparse/random positions and a 1,000-player dense cluster.
- CI coverage for incremental plugin descriptor version changes without a clean build.
- Manual end-to-end integration test plans in English and Brazilian Portuguese.
- Gradle 9.9.2 Wrapper with pinned distribution checksum and CI verification.
- Backend-enforced mute integration contract and HTTP moderation provider.
- Revisioned, idempotent moderation mutations with durable local revision counters and backend compare-and-set requirements.
- Bounded token response subscriber with total-deadline cancellation for stalled HTTP bodies.
- Persistent local mute policy, restored across player reconnects and server restarts.
- CI build artifacts and tag-based GitHub releases.
- Contribution guidelines, code of conduct, and backend contract documentation.
- Runtime permission revalidation that invalidates local active and pending sessions when access is revoked.
- Spatial-grid proximity candidate lookup with exact distance checks and deterministic bounded updates (maximum 128 nearby identities per listener).
- Atomic config replacement for durable moderation revision counters and the local mute mirror.
- Explicit contract and integration tests for ordered LiveKit side effects, including stale in-flight API calls.
- A Gradle verification task that enforces patched Guava 33.8.0-jre on Paper compile and test classpaths.

### Changed
- Default and maximum token lifetime reduced to 600 seconds.
- Gson is compile-only for the plugin artifact and explicitly available to tests.
- Token requests include a deny-only force-muted hint; the backend's persisted policy may impose stricter restrictions.
- JWT claim validation requires HS256 and validates integer exp and required nbf NumericDate claims.
- Plugin-message strings use strict UTF-8 handling.
- Gradle dependency verification with SHA-256 checksums and actionlint validation for GitHub Actions workflows.
- Voice status distinguishes local configuration from backend connectivity, which is checked only when requests are made.
- Proximity update intervals are clamped to 1..1200 ticks; oversized proximity lists are bounded and failed payloads are not cached as delivered.
- Moderation success is not reported as locally persisted if the atomic local mirror write fails; the remote backend confirmation is reported separately.
- CI runs on pushes to principal, pull requests targeting principal, and manual dispatch.

### Security
- JWTs are redacted from credential diagnostic output and malformed backend responses are not included in exception causes.
- HTTP clients do not follow redirects, preventing bearer credentials from being forwarded to redirect targets.
- Cleartext LiveKit WebSocket transport is rejected by default; loopback-only use requires an explicit local-testing opt-in.
- Active and pending sessions are invalidated when the player loses mcraftvoice.use.
