# SPDX-License-Identifier: GPL-3.0-or-later
"""Story scenes that only later versions of the game have, made from your own Steam copy for the GameCube version.

A room of the game is one file on the disc, and its scenes are in a script inside. The Steam version has the same rooms
with the same kind of script, and more scenes in some of them. This copies such a scene to the end of the GameCube script
and makes the script look whether it should start. Everything else in the room stays as it is on the disc.

The result is one file that the runtime reads, see Core/SymphoniaExtras.h. The outfits from outfits.py and the artes from
artes.py go into it as well.
It is made from your copies of both games, so it is for you only.
"""
import hashlib
import os
import re
import struct
import subprocess
import tempfile
import zlib
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from pathlib import Path

NAME = "ExtraStories.dat"
STEAM_NAME = "Tales of Symphonia"
ARCHIVE = "P12E/Data/TOS_Server/Archive/Release/R01/WIN"
MAGIC, BLOCK = b"CWEXTRA1", 2048
SCRIPT = 6  # the script's place in a room's table
SYSTEM = Path(os.environ.get("SystemRoot", "C:/Windows"), "System32")
NO_WINDOW = getattr(subprocess, "CREATE_NO_WINDOW", 0)

# Words of the script language. The number after the first ones belongs to them.
LONG, SHORT, TEXT, VARIABLES = 0x0200, 0x0100, 0x0300, (0x1000, 0x1100, 0x1200)
GOTO, CALL, RETURN, IF_NOT = 0x2001, 0x2002, 0x2003, 0x2004
OUTFIT = [5, 0x3000, 0x4000, 0x205A]  # puts someone into outfit 5, which the GameCube discs don't have
TITLE_NAME, TITLE_GIVEN = [0x3000, 0x4000, 0x2029], [0x3000, 0x4000, 0x208C]  # both come behind the title's number
OWN_VARIABLES = range(0x800, 0x1000)  # those of the room itself. The others belong to the whole game.


class ExtraError(Exception):
    pass


@dataclass
class Room:
    """What to take from the Steam script of a room, and where the GameCube script runs it. All places are in words from
    the start of the code."""
    sha1: str        # of the file on the disc
    steam: int       # name of the script in the Steam archive
    steam_sha1: str
    parts: dict      # name: (from, to)
    hooks: list      # (place, words, part, when): when is BEFORE or AFTER them, or BRANCH if the part can also leave them out
    talks: list = field(default_factory=list)    # (kind, number, part): what a new person says
    cuts: list = field(default_factory=list)     # (from, to) in the Steam script: things the GameCube version doesn't have
    outside: dict = field(default_factory=dict)  # place in the Steam script: same place on GameCube, or None for the part's end
    numbers: dict = field(default_factory=dict)  # of sounds and flags that are different
    variables: dict = field(default_factory=dict)  # that hold the same model on both, under another number


BEFORE, AFTER, BRANCH = range(3)
# A jingle in two versions, and a knock on a door
SOUNDS = {32780: 36, 32781: 37, 5656: 156, 5641: 231, 5646: 250}


ROOMS = {
    # Flanoir, after the night there: Genis and Presea, or Presea and Lloyd. Starts after another night at the inn.
    "map/hra_i00_00.bin": Room("5db4ff9c736addf4ee7f72b52889c47e3f7f1433", 0x7F9B7833,
                               "830eb40a97ee2d3481cb36b9b8774b9f5b84a74f", {"story": (10401, 15299), "check": (944, 1032)},
                               [(697, 7, "check", BEFORE)]),
    "map/hra_t02.bin": Room("116125cc76f45c0f608451c0ccd1be574e5c571c", 0x10A655E9, "b38734e5749d9eeeac66e132a26584a5a5f2f64e",
                            {"genis": (24375, 25607), "presea": (27241, 27989), "check": (954, 1058), "sound": (4, 102)},
                            [(0, 4, "sound", AFTER), (856, 4, "check", BEFORE)]),
    # Altamira: a night in the best room of the hotel, with whoever Lloyd gets along with best. Flag 689 would stop the
    # first scene right after Regal's own story. On the GameCube it means something else, so this asks for 1295 twice.
    "map/art_i00_05.bin": Room("fbc85711e47668c529e9325fd052bab8cd4e6a45", 0x3151C77F,
                               "ac142575c20964b99d6564453a12de706f7760ba", {"night": (1809, 14210), "check": (273, 337)},
                               [(235, 27, "check", BEFORE)], numbers=SOUNDS),
    # The hotel's reception for that, and a play at the beach. It starts here for those who have the book from Mizuho.
    "map/art_i00_00.bin": Room("ad4a5379a302e1ee0c1ab20b03d7282cd28f2290", 0x5495DE14, "5fd6dfdde1963250ec6b4e74348e32ffc6afdd1b",
                               {"reception": (12360, 13467), "desk": (1711, 1767), "theater": (13467, 14467), "check": (641, 703)},
                               [(1386, 6, "desk", BRANCH), (634, 4, "check", BEFORE)], cuts=[(14439, 14448)],
                               outside={2454: 2077, 2456: 2079, 4061: 3684}, numbers=SOUNDS),
    "map/art_t02.bin": Room("e388c680239079112989ebc5684d8d59dbf810e0", 0xDF2D4079, "0a92e076725c569f86cc652008fe037de2802c70",
                            {"play": (28155, 35882), "check": (112, 208), "talk": (9416, 9503)}, [(112, 8, "check", BEFORE)],
                            talks=[(0, 203, "talk")], cuts=[(34369, 34518), (35203, 35352)], numbers=SOUNDS),
    # Altamira: two outings from that hotel, one with Zelos and one with Sheena, and Regal's business
    "map/art_i00_07.bin": Room("bf1d81aa35548cc6ed5ba1958ea4cccacf5aace0", 0x62D6B272,
                          "84eb2fd66e4ea3d1aa222b74ae971363b1d5a556", {"story": (8914, 13174), "check": (332, 391),
                          "sound": (4, 60)}, [(276, 4, "check", BEFORE), (0, 4, "sound", AFTER)], numbers=SOUNDS),
    "map/art_i00b.bin": Room("bdf57a5ab7a51a043d45991bee747abf21453056", 0x5BC78873,
                          "3918601d2ce4097437f894a18e4cf0b6347cb929", {"story": (3557, 7817), "check": (554, 672)}, [(571, 4,
                          "check", BEFORE)], numbers=SOUNDS),
    "map/art_i00_06.bin": Room("94636040b4ba321c174d1b810ffa146f0b220e41", 0xABC9405C,
                          "791266db3f61e1854cc290c14806f32d38fa42f1", {"story": (9740, 11191), "check": (453, 512),
                          "sound": (4, 60)}, [(397, 4, "check", BEFORE), (0, 4, "sound", AFTER)], numbers=SOUNDS),
    "map/art_t04.bin": Room("27136411a58460cd44f40033865d1c4f7822ca19", 0x3ABBF122,
                          "cd5afd5d3d5dae86ec97eab35563f73940717067", {"story": (23317, 41562), "check": (920, 969)}, [(920,
                          4, "check", BEFORE)], numbers=SOUNDS),
    "map/art_i01_02.bin": Room("5e7bee3b007a543380d3b3161b1346709411ab82", 0x42D7AB80,
                          "4d2b78a85da62872d46cc7a5456cfa43956e1f22", {"story": (26296, 27572), "trigger": (25519, 25522),
                          "check": (775, 867), "tour": (1059, 1129), "visit": (25522, 26296)}, [(567, 5, "check", BEFORE),
                          (759, 4, "tour", BEFORE)], talks=[(1, 450, "trigger")], numbers={**SOUNDS, 689: 1330}),
    "map/art_i01_03.bin": Room("4bf8fa3468b6fba1e441ddf9dd61d8df4f692780", 0xB5AE2C31,
                          "f99fe375c2c1f2697ca197b481ebea2664b72069", {"office": (15345, 17442), "check": (769, 813),
                          "sound": (4, 45)}, [(728, 4, "check", BEFORE), (0, 4, "sound", AFTER)], cuts=[(15637, 15645),
                          (15645, 15655), (16638, 16655)], numbers=SOUNDS),
    "map/art_t00.bin": Room("5a94f707322d217e36aebec69e23d7f9982bcbb7", 0x8E3E792D,
                          "6668bca8a95920ea9472e22d674d831bee1de3a7", {"prize": (35062, 36723), "regal": (36723, 38217),
                          "after": (40316, 41677), "check": (1775, 2060), "grave": (29541, 30392)}, [(1775, 7, "check",
                          BEFORE)], cuts=[(36428, 36529)], numbers={**SOUNDS, 689: 1330}),
    # Luin, once it is rebuilt completely
    "map/rui_t00.bin": Room("2abcf014a303fab4826e867d2dfb93478ac40b69", 0x7F94A879,
                          "dbf718465db4947a8e077f2839c15bf0413caf91", {"story": (26564, 27147), "check": (24497, 24546)},
                          [(23838, 4, "check", BRANCH)], outside={24765: 24029}, numbers=SOUNDS),
    "map/rui_t02.bin": Room("69fec3c6adb5aa33f8dc8e26904e06e393dfffe9", 0xE6353A74,
                          "03cea5774498685fe055898e7df376b15564474a", {"story": (17057, 17640), "check": (14990, 15039)},
                          [(14329, 4, "check", BRANCH)], outside={15258: 14520}, numbers=SOUNDS),
    "map/rui_t05.bin": Room("1654686e025c1ed7714f2e72f094cbc192e6ea38", 0x98D2CCA5,
                          "8592decb7947681a754fcc46ea2447b7f8e8e224", {"story": (20382, 20966), "check": (18316, 18365)},
                          [(17622, 4, "check", BRANCH)], outside={18584: 17813}, numbers=SOUNDS),
    "map/rui_t08.bin": Room("e655ba971dc0b65504dabbebc23459940f5da299", 0x8231A631,
                          "ae36b403c85b4bde7b2c6d69739690bcc4490527", {"story": (18605, 19189), "check": (16539, 16588)},
                          [(15885, 4, "check", BRANCH)], outside={16807: 16076}, numbers=SOUNDS),
    "map/rui_t10.bin": Room("9a22c2d87b6c90c24cb9a14f4bca374fad4bb24f", 0x2EA4ECAD,
                          "8a076b4928be25b607457685f1135916f2ab27cd", {"story": (14979, 18816), "check": (2160, 2202)},
                          [(1906, 4, "check", BEFORE)], numbers=SOUNDS),
    # Zelos's sister, Kratos and Lloyd in Mizuho, Kuchinawa, a sick mother in Heimdall, and Virginia in Exire
    "map/chu_i11_01.bin": Room("578d0ed841baf5bf7760d4a692e09acf1c1a3559", 0x4D7496D4,
                          "924efe550735bc4c1c2cb7a0975c67617a8ab85f", {"first": (2677, 3383), "second": (3383, 4479),
                          "check": (2334, 2640)}, [(2099, 5, "check", BRANCH)], outside={2676: 2135}, numbers=SOUNDS),
    "map/iga_i00.bin": Room("ab68b6561ecf231048b3a29753f1ad9137659a88", 0x5AAB7766,
                          "023873396b9ab36fbc1b1b1d9b2793db9788d0a1", {"story": (38964, 42688), "check": (19861, 19908),
                          "tour": (1583, 1630), "tiga": (33784, 35281)}, [(19479, 5, "check", BRANCH), (1583, 4, "tour",
                          BEFORE)], outside={19984: 19676}, numbers=SOUNDS),
    "map/igb_t00.bin": Room("a7decbec6bbd0428257bad1bbfb3655a3eca346a", 0x00FBD7F4,
                          "4b603512dee679371ad678cd5dd3fc6cdde5c17c", {"charm": (6365, 6728), "end": (7069, 7109)}, [(6062, 5,
                          "charm", BEFORE), (6403, 5, "end", BEFORE)], numbers=SOUNDS, variables={0x858: 0x850}),
    "map/hea_t00.bin": Room("af2c77370197f6e3c58ac739cf539369ed4d0210", 0xE3E2AB26,
                          "34f393d78202801478be05babbaf357f778f3fa5", {"make": (30438, 30509), "boy": (31044, 31095),
                          "mother": (31095, 31146), "story": (31146, 32253)}, [(30113, 4, "make", BEFORE)], talks=[(0, 31,
                          "boy"), (0, 50, "mother")], numbers=SOUNDS),
    "map/exz_i02.bin": Room("dd5971613d21ca90fbf1148b4f324ec2505d2350", 0x56BF12A4,
                          "b0af4eca4c6d6031a8b13a4c15dd0846200df0ba", {"visit": (102, 141), "make": (4320, 4495),
                          "talk": (4495, 4690), "story": (4876, 5818)}, [(61, 4, "visit", BEFORE)], talks=[(0, 200, "talk")],
                          outside={797: 443}, numbers=SOUNDS),
    # Dirk's house: Colette, and the grave of Lloyd's mother
    "map/loy_i00_00.bin": Room("4970fde2647627b34e34119da6736b7fc57375ac", 0x0C499FBD,
                          "18fac42fd32521a31c6968122598026a8cc46ad1", {"story": (51685, 52734), "check": (20120, 20193)},
                          [(19704, 4, "check", BRANCH)], outside={20258: None, 20323: 19864, 20256: 19864},
                          numbers=SOUNDS, variables={0x814: 0x80C}),
    "map/loy_t00.bin": Room("fd896124961e8148000f848bd64c81e8e737c22d", 0xF08FE243,
                          "72b9139f69e90df8f7807dab9efcd4c2cee755cb", {"story": (28777, 32158), "check": (750, 826),
                          "make": (142, 182), "grave": (20121, 20126), "mom": (26605, 27728)}, [(710, 5, "check", BEFORE),
                          (142, 5, "make", BEFORE)], talks=[(0, 107, "grave")], cuts=[(28944, 28952), (28952, 28962), (29334,
                          29348), (29936, 29949), (29982, 29999), (30275, 30289), (30296, 30310), (30317, 30331), (30566,
                          30579), (31346, 31359), (31550, 31563)], outside={830: None}, numbers=SOUNDS),
    "map/loy_t01.bin": Room("6062e3faab5bf47157855ad6ff0618873edf0596", 0x183C2AB4,
                          "d8119dcf23fcd0b960522aa2f75a4862f6fe8aba", {"make": (128, 168), "grave": (15360, 15365),
                          "mom": (15515, 16599)}, [(128, 5, "make", BEFORE)], talks=[(0, 104, "grave")], numbers=SOUNDS),
    # The round trip before the Tower of Salvation. It starts at the way out of a temple.
    "map/ice_d00.bin": Room("e1877bcf57d3a418313c7039eaa547d6a8f4a208", 0x52580B39,
                          "81c0503b18a18b3eef0b0bfcd56217e732a183b5", {"check": (1389, 1460), "story": (11484, 12197)},
                          [(1084, 4, "check", BRANCH)], outside={1478: 1102}, numbers=SOUNDS),
    "map/dar_d00.bin": Room("dae23bfbfb91b0efe926a906b6acd0e8d0f7a6ec", 0xE5C5699A,
                          "f028497d713f2663a7a70b1ba973851515565318", {"check": (869, 937)}, [(636, 4, "check", BRANCH)],
                          outside={955: 654}, numbers=SOUNDS),
    "map/gra_d00.bin": Room("e93227febb6b7b4f6fb607683e523dde5cdeafe5", 0x99E58A81,
                          "ea9a4679a2a1f0920ae21212402b332c1799b773", {"check": (2009, 2077)}, [(1776, 4, "check", BRANCH)],
                          outside={2095: 1794}, numbers=SOUNDS),
    "map/win_d00.bin": Room("1b78e4e29d793b6d18e0928a23e10f0d6a3bf8ec", 0xE0287D60,
                          "067a25a35810b418701944b0c0809271c39c0b75", {"check": (8664, 8732)}, [(8455, 4, "check", BRANCH)],
                          outside={8749: 8472}, numbers=SOUNDS),
    "map/fir_d00.bin": Room("5a48bf2c6caf95bca38c7037c204109dd7d20a40", 0x01BAF04F,
                          "7bbac4d93c3ae6c36094acf54ec3ccdcaf3dbd9d", {"check": (856, 924)}, [(623, 4, "check", BRANCH)],
                          outside={941: 640}, numbers=SOUNDS),
    "map/gyp_t00.bin": Room("e6be0d95e5c1c5e1db16d7a5025e101ab785dce1", 0x4E7D6C9D,
                          "7aeba64c1eccf4a89becab30f9f52412f8fa08b9", {"check": (234, 390), "plan": (51903, 52761),
                          "end": (54067, 55033)}, [(234, 4, "check", BEFORE)], numbers=SOUNDS),
    "map/gyp_t00c.bin": Room("6bc5420306e07a209c6bd67ae8e7ec02a550c7e4", 0x1FD08855,
                          "9d6f6b595179117240a4379f4fc2966199e96250", {"check": (234, 321), "night": (7321, 8627)}, [(234, 4,
                          "check", BEFORE)], numbers=SOUNDS),
    "map/mer_t00.bin": Room("97ae447b4ee2d583ef8ec754a9060c5bd23566a2", 0x2F948386,
                          "dd5100a7c06b0338e476b902cd5c8527f0f876b8", {"check": (1067, 1209), "story": (44545, 45543)},
                          [(1067, 4, "check", BEFORE)], numbers=SOUNDS),
    "map/mer_t02.bin": Room("13925dc309d14f7566826f1eb8c69761f91f9b10", 0x05D5E1E1,
                          "9fa9dd7c2d8374cd45af953c1feaca487c2ee272", {"check": (259, 306), "home": (23003, 24397)}, [(259, 4,
                          "check", BEFORE)], numbers=SOUNDS),
    "map/psy_t00.bin": Room("74d1d74abd3175dca9957ec06da3a6bb7a278021", 0x794F1F61,
                          "de5ff6a5006b0431264f6b27fabbbb621e109970", {"check": (651, 793), "story": (47970, 48902)}, [(636,
                          4, "check", BEFORE)], numbers=SOUNDS),
    "map/psy_i07.bin": Room("6e9daa43fd5b2773a9207cb73960123c37706f59", 0xE3A5C22D,
                          "0dac394c3822fe132e1278a81b2e0beaadadd8d4", {"check": (287, 334), "story": (28946, 29711)}, [(287,
                          4, "check", BEFORE)], numbers=SOUNDS),
    "map/ozb_t01.bin": Room("ca1f60535924f9e11156bea47e5979b1c6f69952", 0xECC34DF9,
                          "8f1fe4240bd373979ef7e739b9a51fec183c7e89", {"check": (274, 321), "story": (22265, 23951)}, [(274,
                          4, "check", BEFORE)], numbers=SOUNDS),
    "map/iga_t00.bin": Room("47daa42c9b5bac2e8def53371109ea0646143fcc", 0x00CF9A2C,
                          "ecd49ee8470514ec9df68ee8a6c939527ba5b330", {"check": (2234, 2376), "story": (42123, 42970)},
                          [(2234, 4, "check", BEFORE)], numbers=SOUNDS),
    "map/dwa_t00.bin": Room("34021eec4affbc2b46e2d18dc5c7820159a1b1ec", 0xA442CA6E,
                          "2e72756a428bf962cb8705445de4b8f011158df6", {"check": (743, 798), "story": (35576, 38602)}, [(743,
                          4, "check", BEFORE)], numbers=SOUNDS),
    # Five old books
    "map/isa_i03_01.bin": Room("952d99195552070830a62e3e4d71b5ae79eed694", 0x21F0D23B,
                          "5cc95d36bcf124d95f44cb5817b747a9a330d53c", {"make": (112, 183), "book": (671, 1291)}, [(112, 4,
                          "make", BEFORE)], talks=[(0, 310, "book")], numbers=SOUNDS),
    "map/bar_i06_01.bin": Room("29eb48b3004f6b4090b4b19c68f2aec65a170761", 0x8B333CF8,
                          "49b2ad9ee021a2758a945b51023b2f05d9c292f1", {"make": (10611, 10707), "book": (18865, 20440)},
                          [(10425, 4, "make", BEFORE)], talks=[(0, 100, "book")], numbers=SOUNDS),
    "map/ask_i08_01.bin": Room("669ca725f592bdac543e2b488eb75ea237a9065f", 0x6E5A32B3,
                          "3f9da14cbb0870f27e4241d89057b3e8b6df5bec", {"make": (87, 224), "first": (743, 1153),
                          "second": (1153, 1386), "story": (3425, 4990)}, [(87, 4, "make", BEFORE)], talks=[(0, 100, "first"),
                          (0, 101, "second")], numbers=SOUNDS),
    "map/ask_i02_02.bin": Room("9fbfd461c3ee38ceb10ca87e76a0f52ffd065ed4", 0x03DBD983,
                          "85ed6df0398bb887b376ccf170bd5abd0051f325", {"make": (23, 100), "book": (10259, 11208)}, [(23, 4,
                          "make", BEFORE)], talks=[(0, 100, "book")], numbers=SOUNDS),
    "map/ask_i07_01.bin": Room("b14d3e5e29ad7d00dc6d5ab67b99d21286c8e5c8", 0x84FEFAB9,
                          "9a332227de3166f46b7b8361ace69e829e680f80", {"make": (148, 217), "book": (2821, 3445)}, [(148, 4,
                          "make", BEFORE)], talks=[(0, 100, "book")], numbers=SOUNDS),
    "map/mer_i09_01.bin": Room("0ac51e3733a1cb35aa7d5b0077afa23b12b86e07", 0x7A400A2E,
                          "d4f6eb85d2a31cfb12a9a8bdcaa9d86802812bdb", {"make": (125, 201), "book": (905, 1104),
                          "story": (3526, 4107)}, [(127, 4, "make", BEFORE)], talks=[(0, 100, "book")], numbers=SOUNDS),
    # Yuan
    "map/dwa_i00_00.bin": Room("c259f17fa67521d6cf37032862b4fb23d63bdc12", 0xEE11C99D,
                          "d0169f3fbd561af06eb1e163e68c7ebf4b200d56", {"check": (36924, 36965), "story": (50106, 50460)},
                          [(35995, 4, "check", BRANCH)], outside={37391: 36421}, numbers=SOUNDS),
    "map/har_d07_00.bin": Room("00896b3c6fc8896626c4881eacaf16cdfeb8ddf5", 0x773C2974,
                          "6730dd6f112ee9dba966babd63c883fadcdd61ea", {"make": (212, 299), "talk": (26544, 26622),
                          "story": (26858, 28178)}, [(212, 4, "make", BEFORE)], talks=[(0, 200, "talk")], numbers=SOUNDS),
    # Palmacosta's reward
    "map/bar_t02.bin": Room("6f4d58e0592c765dc43f0a24ba1848ccbb3499c2", 0xB84432C6,
                          "417fc5a5aeaa8c680a667806faf37240897350f2", {"check": (2634, 2730), "story": (25488, 26735)},
                          [(2634, 5, "check", BEFORE)], numbers=SOUNDS),
    "map/bar_i04_00.bin": Room("240d93220bed6bbf31ef9375ed9f2c1e9b58db31", 0x4D20CAF8,
                          "673c0ff68ed626fe46337ddf8d8762baaa5634bc", {"check": (2537, 2601), "story": (24811, 28709)},
                          [(2298, 4, "check", BEFORE)], numbers={**SOUNDS, 262: 201}),
    # Raine and Linar in Asgard, and Zelos in front of Flanoir's sculpture
    "map/ask_i07_00.bin": Room("cee831a91a402a0cd9adf058be7d87aabbc1f20c", 0x946E3966,
                          "cfe2e6b0fbae62be58b23eaadd324f143c850b6e", {"one": (10961, 11005), "two": (11107, 11151),
                          "three": (11253, 11297), "four": (11343, 11387), "story": (12807, 14363)}, [(10638, 4, "one",
                          BRANCH), (10740, 4, "two", BRANCH), (10842, 4, "three", BRANCH), (10888, 4, "four", BRANCH)],
                          outside={11040: 10673, 11186: 10775, 11332: 10877, 11513: 10923}, numbers=SOUNDS),
    "map/hra_t01.bin": Room("084e8cbaf5c42e745c20a5776e98aa9453a74a4c", 0x4FE64144,
                          "e72f3f11f4f3154ca3bf4cccf2a123c9b9d5a4b0", {"zone": (679, 710), "go": (1936, 1990),
                          "story": (13851, 15543)}, [(679, 4, "zone", BEFORE)], talks=[(1, 3010, "go")], numbers=SOUNDS),
}


def find_steam():
    """The folder of the Steam version, or None."""
    homes = [Path(os.environ.get("ProgramFiles(x86)", "C:/Program Files (x86)"), "Steam")]
    try:
        import winreg
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, r"Software\Valve\Steam") as key:
            homes.insert(0, Path(winreg.QueryValueEx(key, "SteamPath")[0]))
    except (ImportError, OSError):
        pass
    for home in homes:
        try:
            text = (home / "steamapps/libraryfolders.vdf").read_text(encoding="utf-8", errors="replace")
        except OSError:
            text = ""
        for library in [home, *(Path(p.replace("\\\\", "\\")) for p in re.findall(r'"path"\s+"([^"]+)"', text))]:
            folder = library / "steamapps/common" / STEAM_NAME
            if is_steam(folder):
                return folder
    return None


def is_steam(folder):
    return Path(folder, ARCHIVE, "TLFILE.TLDAT").is_file()


class Steam:
    """The big archive of the Steam version. It is only read."""
    ENTRY = 40

    def __init__(self, folder):
        folder = Path(folder, ARCHIVE)
        index = (folder / "FILEHEADER.TOFHDB").read_bytes()
        try:
            names, count = struct.unpack_from("<2I", index, 8)
            files, _ = struct.unpack_from("<2I", index, 0x18)  # both places count from the number itself
            self.places = dict(struct.iter_unpack("<2I", index[8 + names:8 + names + 8 * count]))
            self.entries = index[0x18 + files:]
        except struct.error:
            raise ExtraError("This Steam copy can't be read.") from None
        self.file = open(folder / "TLFILE.TLDAT", "rb")

    def __enter__(self):
        return self

    def __exit__(self, *_):
        self.file.close()

    def read(self, name):
        if name not in self.places:
            raise ExtraError("This Steam version is different. It lacks a scene.")
        at = self.places[name] * self.ENTRY
        if at + self.ENTRY > len(self.entries):
            raise ExtraError("This Steam copy can't be read.")
        size, packed, start = struct.unpack_from("<3Q", self.entries, at)
        self.file.seek(start)
        data = self.file.read(packed)
        if data[:4] != b"TLZC":
            return data
        out, rest = b"", data[24:]
        try:
            while rest and len(out) < size:  # one stream for each part
                stream = zlib.decompressobj(-15)
                out += stream.decompress(rest)
                rest = stream.unused_data
        except zlib.error:
            raise ExtraError("This Steam copy is damaged. Let Steam check its files.") from None
        return out


class Script:
    """order is ">" for the GameCube and "<" for Steam. start: words in front of the code. first: where a room begins in it.
    threads: what else can start, for example when somebody is talked to.
    lines: the text, one after another."""

    def __init__(self, data, order):
        self.start, self.first, end, threads = struct.unpack_from(f"{order}4H", data)
        self.threads = struct.unpack_from(f"{order}{3 * threads}I", data, 8)  # kind, number, place
        self.code = list(struct.unpack_from(f"{order}{end - self.start}H", data, 2 * self.start))
        text = data[2 * end:]
        places = struct.unpack_from(f"{order}{struct.unpack_from(f'{order}I', text)[0] // 4}I", text)
        ends = dict(zip(ordered := sorted(set(places)), [*ordered[1:], len(text)]))
        self.lines = [text[at:ends[at]] for at in places]

    def pack(self):
        end = self.start + len(self.code)
        if end > 0xFFFF:
            raise ExtraError("The scenes don't fit.")
        places, at = [], 4 * len(self.lines)
        for line in self.lines:
            places.append(at)
            at += len(line)
        return b"".join([struct.pack(f">4H{len(self.threads)}I", self.start, self.first, end, len(self.threads) // 3, *self.threads),
                         struct.pack(f">{len(self.code)}H", *self.code), struct.pack(f">{len(places)}I", *places), *self.lines])


def words(code):
    """The places of the words that are instructions, without the numbers that belong to them."""
    at = 0
    while at < len(code):
        yield at
        word = code[at]
        at += 3 if word == LONG else 2 if word in (SHORT, TEXT, *VARIABLES, GOTO, CALL, IF_NOT) else 1


def convert_line(line):
    """A line can have script words inside: a code, for some a second one, then words up to 20FF. Turns those around."""
    out, at = bytearray(), 0
    while at < len(line):
        byte = line[at]
        if 0x81 <= byte <= 0x9F or 0xE0 <= byte <= 0xFC:  # half of a Japanese letter
            out += line[at:at + 2]
            at += 2
            continue
        out.append(byte)
        at += 1
        if byte == 0 or byte >= 0x20 or byte in b"\n\f\r":
            continue
        if byte == 0x1F:
            out += line[at:at + 1]
            at += 1
        inside = []
        while at + 2 <= len(line) and (not inside or inside[-1] != 0x20FF):
            inside.append(struct.unpack_from("<H", line, at)[0])
            at += 2
        if not inside or inside[-1] != 0x20FF:
            raise ExtraError("A line of a scene can't be read.")
        out += struct.pack(f">{len(inside)}H", *inside)
    return bytes(out)


def add_scenes(script, steam, room):
    """Adds parts of the Steam script to the GameCube script, and runs them at the hooks."""
    code, parts = script.code, room.parts
    jumps = {code[at + 1] for at in words(code) if code[at] in (GOTO, CALL, IF_NOT)} | set(script.threads[2::3])
    own = [code[at + 1] for at in words(code) if code[at] in VARIABLES and code[at + 1] in OWN_VARIABLES]
    free = max(own, default=OWN_VARIABLES.start - 4) // 4 * 4 + 4
    variables, lines, starts, end = {}, {}, {}, len(code)
    ends = {name: [RETURN, RETURN] if when == BRANCH else [RETURN] for _, _, name, when in room.hooks}
    for name, (first, last) in parts.items():
        starts[name] = end
        end += last - first + len(ends.setdefault(name, [RETURN]))

    def moved(place, name):
        if place in room.outside:
            place_here = room.outside[place]
            return starts[name] + parts[name][1] - parts[name][0] if place_here is None else place_here
        first, last = parts[name]
        if first <= place <= last:
            return starts[name] + place - first
        for other, (first, last) in parts.items():
            if first <= place < last:
                return starts[other] + place - first
        raise ExtraError("A scene needs more than what was copied.")

    for name, (first, last) in parts.items():
        part = steam.code[first:last]
        for cut, after in room.cuts:
            if first <= cut and after <= last:
                part[cut - first:after - first] = [GOTO, after, *[RETURN] * (after - cut - 2)]
        for at in list(words(part)):
            word = part[at]
            if word in (GOTO, CALL, IF_NOT):
                part[at + 1] = moved(part[at + 1], name)
            elif word == TEXT:
                if part[at + 1] not in lines:
                    lines[part[at + 1]] = len(script.lines)
                    script.lines.append(convert_line(steam.lines[part[at + 1]]))
                part[at + 1] = lines[part[at + 1]]
            elif word in VARIABLES and part[at + 1] in room.variables:
                part[at + 1] = room.variables[part[at + 1]]
            elif word in VARIABLES and part[at + 1] in OWN_VARIABLES:
                part[at + 1] = variables.setdefault(part[at + 1], free + 4 * len(variables))
            elif word == SHORT and part[at + 1] in room.numbers:
                part[at + 1] = room.numbers[part[at + 1]]
            elif word == LONG and part[at + 2] == 0 and part[at + 1] in room.numbers:
                part[at + 1] = room.numbers[part[at + 1]]
        for at in range(3, len(part) - 3):
            if part[at:at + 4] == OUTFIT:  # they keep their clothes: jump over it, from the member's number on
                after = at + 4 + (part[at + 4:at + 5] == [0x3000])
                part[at - 3:at - 1] = GOTO, starts[name] + after
        for at in list(words(part)):  # the new titles belong to new costumes, and their numbers to other titles here
            number = part[at:at + 1 + (part[at] == SHORT)]
            if part[at + len(number):at + len(number) + 3] == TITLE_NAME:
                given = number + TITLE_GIVEN
                after = next(i for i in range(at, len(part)) if part[i:i + len(given)] == given) + len(given)
                part[at:at + 2] = GOTO, starts[name] + after + (part[after:after + 1] == [0x3000])
        code += [*part, *ends[name]]
    for place, count, name, when in room.hooks:
        if count < 4 or any(place < jump < place + count for jump in jumps):
            raise ExtraError("A scene can't be added here.")
        old, new = code[place:place + count], [CALL, starts[name]]
        if when == BRANCH:  # the part goes on with the old words at its end
            last = starts[name] + parts[name][1] - parts[name][0]
            code[last:last + 2] = GOTO, len(code)
            code[place:place + 2] = GOTO, starts[name]
            code += [*old, GOTO, place + count]
        else:
            code[place:place + 4] = CALL, len(code), GOTO, place + count
            code += [*(old + new if when == AFTER else new + old), RETURN]
    for kind, number, name in room.talks:
        script.threads += kind, number, starts[name]
        script.start += 6


def unpack_room(path):
    result = subprocess.run([str(SYSTEM / "tar.exe"), "-xOf", str(path)], capture_output=True, creationflags=NO_WINDOW)
    if result.returncode or not result.stdout:
        raise ExtraError("A room of the game can't be unpacked.")
    return result.stdout


def pack_room(data):
    """A cabinet of the kind that is on the disc"""
    with tempfile.TemporaryDirectory() as folder:
        Path(folder, "room.bin").write_bytes(data)
        os.utime(Path(folder, "room.bin"), (1e9, 1e9))  # it is stored, and the result should always be the same
        # Windows' own tool takes folders with odd letters only as "here".
        Path(folder, "room.ddf").write_text("\n".join(
            [".Set ReservePerCabinetSize=8", ".Set CabinetNameTemplate=room.cab", ".Set DiskDirectoryTemplate=.", ".Set Cabinet=on",
             ".Set Compress=on", ".Set CompressionType=LZX", ".Set CompressionMemory=15", ".Set MaxDiskSize=0",
             ".Set InfFileName=nul", ".Set RptFileName=nul", "room.bin room.bin", ""]))
        result = subprocess.run([str(SYSTEM / "makecab.exe"), "/F", "room.ddf"], cwd=folder, capture_output=True, creationflags=NO_WINDOW)
        cabinet = Path(folder, "room.cab")
        if result.returncode or not cabinet.exists():
            raise ExtraError("A room of the game can't be packed.")
        return cabinet.read_bytes()


def make_room(data, room, steam):
    """data is the unpacked room, steam the Steam script."""
    count = struct.unpack_from(">I", data)[0]
    places = struct.unpack_from(f">{count}I", data, 4)
    start = places[SCRIPT]
    end = min(place for place in places if place > start)
    script = Script(data[start:end], ">")
    add_scenes(script, Script(steam, "<"), room)
    new = script.pack()
    new += bytes(-len(new) % 32)
    longer = len(new) - (end - start)
    places = [place + longer if place > start else place for place in places]
    return data[:4] + struct.pack(f">{count}I", *places) + data[4 + 4 * count:start] + new + data[end:]


def head_size(files):
    return -(-(12 + 48 * files) // BLOCK) * BLOCK


def make(steam_folder, disc_folder, target):
    """Writes the file with the changed rooms, the outfits and the artes. disc_folder is where the files of disc 1 are."""
    from . import artes, outfits  # they need this module
    work = []
    with Steam(steam_folder) as steam:
        for path, room in ROOMS.items():
            folder, name = path.split("/")
            file = Path(disc_folder, folder.upper(), name)
            if not file.exists():
                file = Path(disc_folder, folder, name)
            packed, script = file.read_bytes(), steam.read(room.steam)
            if hashlib.sha1(packed).hexdigest() != room.sha1:
                raise ExtraError("The files of disc 1 have been changed.")
            if hashlib.sha1(script).hexdigest() != room.steam_sha1:
                raise ExtraError("This Steam version is different. Its scenes can't be used.")
            work.append((path, len(packed), file, room, script))

        def made(path, size, file, room, script):
            return path, size, pack_room(make_room(unpack_room(file), room, script))
        with ThreadPoolExecutor() as pool:  # most of the time goes into Windows' own packer
            files = [pool.submit(made, *one) for one in work]
            try:
                for path, size, data, battle in outfits.make(steam, disc_folder):
                    files.append(pool.submit(lambda path, size, data, battle: (path, size, pack_room(data) if battle else data), path, size, data, battle))
                files = [*(one.result() for one in files), (artes.NAME, 0, artes.make(steam))]
            except BaseException:
                pool.shutdown(cancel_futures=True)
                raise
    head = head_size(len(files))
    at, table, body = head, [struct.pack("<8sI", MAGIC, len(files))], []
    for path, size, data in files:
        table.append(struct.pack("<32s4I", path.encode(), size, at, len(data), zlib.crc32(data)))
        body.append(data + bytes(-len(data) % BLOCK))
        at += len(body[-1])
    target = Path(target)
    target.parent.mkdir(parents=True, exist_ok=True)
    part = target.with_suffix(".part")
    part.write_bytes(b"".join(table).ljust(head, b"\0") + b"".join(body))
    part.replace(target)


def _contents(path):
    """The paths of the files in it"""
    try:
        with open(path, "rb") as file:
            magic, count = struct.unpack("<8sI", file.read(12))
            if magic != MAGIC or count > 4096:
                return []
            return [name.rstrip(b"\0").decode() for name, *_ in struct.iter_unpack("<32s4I", file.read(48 * count))]
    except (OSError, struct.error, UnicodeDecodeError):
        return []


def usable(path):
    """Whether this file has the rooms above"""
    return _contents(path)[:len(ROOMS)] == list(ROOMS)


def complete(path):
    """Whether it also has the outfits and artes. Files from before 1.5.0 only have the rooms."""
    from . import artes, outfits
    return _contents(path)[len(ROOMS):] == [*(one[0] for one in outfits.targets()), artes.NAME]
