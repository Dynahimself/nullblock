package dev.dyna.nullblock.words

/**
 * The curated words behind [WordDictionary]: one per line, then its clue, in short, medium and
 * long blocks. A saved run keeps its own words and clues, but the order of the lines feeds the
 * deal. Adding, removing or moving a word therefore needs a new [WordFairnessSpec.version].
 */
internal object WordBank {
    /** Never left on a board by chance. Plain text, so anyone can check what is kept out. */
    const val BLOCKED = "FUCK SHIT CUNT COCK DICK TWAT SLUT WHORE BITCH PUSSY PENIS PORN WANK RAPE NAZI FAG NIGG KIKE " +
        "SPIC COON CHINK DYKE PAKI TRANNY RETARD"

    const val SYSTEMS = """
CACHE Fast store for recent data
STACK Last in, first out
QUEUE First in, first out
HEAP Pool for dynamic allocation
MUTEX Lock that one thread holds
SHELL Turns typed commands into actions
REGEX Pattern language for matching text
PIXEL Smallest dot on a screen
LINUX Kernel started in Helsinki
NIXOS Whole machine from one config
FLAKE Nix project with pinned inputs
PATCH Small fix for shipped code
PROXY Server that forwards your requests
TOKEN Smallest unit a lexer emits
ARRAY Elements at consecutive addresses
FRAME Packet of the link layer
BYTE Eight bits taken together
PORT Numbered endpoint on a host
NODE One point in a graph
HASH Fixed length digest of anything
FORK Unix call that duplicates processes
LOOP Block that repeats itself
ROOT Unix user with every privilege
CORE One of a chip's processors
DISK Spinning platter for storage
DEBUG Hunt down a program's faults
VIRUS Malware that infects other files
MODEM Turns bits into line signals
CLOUD Computers you rent from afar
TUPLE Fixed ordered group of values
FIBER Glass strand carrying light signals
ALIAS Second name for one thing
SCOPE Region where a name lives
YIELD Give up the processor willingly
PAGE Fixed block of virtual memory
CODEC Compresses and restores media

KERNEL Core of an operating system
BINARY Number system with two digits
SOCKET Endpoint of a network connection
THREAD Lightweight path of execution
BUFFER Temporary holding area for data
CIPHER Algorithm that scrambles a message
VECTOR Resizable array in C++
PARITY Extra bit that catches errors
LINKER Joins object files into programs
DAEMON Unix process in the background
SYNTAX Grammar rules of a language
DOCKER Whale that ships containers
ROUTER Forwards packets between networks
LATENCY Delay before data arrives
MEMORY Where running programs keep data
OPCODE Number that names an instruction
PACKET Small parcel of network data
SERVER Answers requests from many clients
CLIENT The side that sends requests
DRIVER Lets software speak to hardware
PYTHON Language where indentation matters
POINTER Variable holding a memory address
INTEGER Number type without any fraction
BOOLEAN Type with only two values
GATEWAY Exit from the local network
MODULE Self contained unit of code
MUTABLE Can change after creation
RUNTIME Period while a program executes
LAMBDA Function without a name
CURSOR Blinking mark where text lands
SCRIPT Program run without compiling first
BRANCH Parallel line of Git history
COMMIT Snapshot recorded in Git
SEGMENT Contiguous slice of address space
NETWORK Computers that can reach each other
CIRCUIT Closed path for electric current
SILICON Element inside almost every chip
ARCHIVE Many files packed as one
CLUSTER Many machines acting as one
SANDBOX Isolated space for untrusted code
TERNARY Operator that takes three operands
PAYLOAD Useful part of a packet
CLOSURE Function that remembers its surroundings
CONSOLE Text interface of a machine
LIBRARY Reusable code others can call

COMPILER Translates source to machine code
PIPELINE Stages that overlap their work
REGISTER Fastest storage inside a processor
PROTOCOL Agreed rules for exchanging data
FIREWALL Blocks unwanted network traffic
DEADLOCK Two threads waiting forever
DATABASE Organised store you can query
ITERATOR Walks a collection in order
OVERFLOW Result too big to fit
FIRMWARE Software baked into a device
TERMINAL Window for typing commands
KEYBOARD Input device full of switches
FUNCTION Named code that returns values
VARIABLE Named value that may change
CHECKSUM Small value proving data intact
ETHERNET Wired standard for local networks
PASSWORD Secret typed to get in
RESOLVER Turns domain names into addresses
RECURSION Solving something by calling yourself
ALGORITHM Finite recipe for solving problems
BANDWIDTH Most data a link carries
CONTAINER Isolated process with its files
INTERRUPT Signal that demands immediate attention
SEMAPHORE Counter guarding shared resources
PROCESSOR Chip that executes instructions
HEURISTIC Good guess without a guarantee
SCHEDULER Decides which process runs next
HYPERVISOR Runs many virtual machines
MIDDLEWARE Glue between app and system
REPOSITORY Where a project's history lives
ENCRYPTION Unreadable to all without keys
CONCURRENT Overlapping in time
THROUGHPUT Work completed per second
"""

    const val COSMOS = """
ORBIT Path around a heavier body
COMET Icy body with a tail
EARTH Third planet from the Sun
VENUS Hottest of the eight planets
MARS Red planet with two moons
MOON Our only natural satellite
STAR Ball of gas fusing hydrogen
NOVA Sudden flare of a white dwarf
ATOM Nucleus wrapped in electrons
QUARK Building block of protons
BOSON Force carrier such as gluons
LASER Narrow beam of coherent light
SOLAR Relating to our Sun
LUNAR Relating to the Moon
PLUTO Dwarf planet demoted in 2006
TITAN Largest moon of Saturn
DUST Fine grains between the stars
VOID Region almost empty of galaxies
FLUX Flow through a surface
MASS How much matter something holds
FORCE Whatever changes an object's motion
PHASE Crescent, quarter, gibbous or full
PROBE Uncrewed craft sent to explore
ROVER Wheeled robot on Mars
ORION Hunter among the constellations
VEGA Brightest star in Lyra
RIGEL Blue supergiant at Orion's foot
CERES Dwarf planet in the asteroid belt
HALO Dark matter around a galaxy
WAVE Disturbance that carries energy
FIELD Quantity defined at every point
GAMMA Most energetic kind of ray
SPIN Quantum form of angular momentum
RADIO Longest waves of the spectrum
UMBRA Darkest part of a shadow

NEBULA Cloud of gas and dust
QUASAR Blazing core of a distant galaxy
PULSAR Neutron star that sweeps beams
PHOTON Single particle of light
COSMOS Universe seen as an ordered whole
ECLIPSE One body hides another
ZENITH Point directly overhead
APOGEE Orbital point farthest from Earth
PERIGEE Orbital point closest to Earth
PROTON Positive particle in every nucleus
GALAXY Billions of stars bound together
PLASMA Gas of free charged particles
PLANET Round body that cleared its orbit
SATURN World with the brightest rings
JUPITER Largest planet around the Sun
MERCURY Smallest planet, nearest the Sun
NEPTUNE Outermost of the eight planets
URANUS World that spins on its side
METEOR Streak of light overhead
NEUTRON Nuclear particle without charge
NUCLEUS Dense centre of an atom
CRATER Bowl left by an impact
ROCKET Rises by throwing exhaust down
GRAVITY Pull between any two masses
HUBBLE Space telescope launched in 1990
APOLLO Program that reached the Moon
CORONA Faint outer atmosphere of stars
SUNSPOT Cooler dark patch on Sol
HELIUM Second lightest element
FUSION Joins nuclei and frees energy
FISSION Splits a heavy nucleus
ENTROPY Measure of disorder
KELVIN Temperature scale from absolute zero
ISOTOPE Same element, different neutron count
VOYAGER Probe now in interstellar space
GALILEO Saw moons of Jupiter in 1610
KEPLER Found that orbits are ellipses
NEWTON Wrote three laws of motion
PARSEC About 3.26 light years
AURORA Polar glow from solar wind
EQUINOX Day and night nearly equal
POLARIS Star almost above the pole
EUROPA Icy moon hiding an ocean
INERTIA Resistance to change in motion
VACUUM Space empty of matter
TRANSIT Planet crossing the solar disc

ASTEROID Rocky body smaller than planets
ELECTRON Light particle with negative charge
UNIVERSE All of space and time
REDSHIFT Light stretched by receding sources
SPECTRUM Light spread out by wavelength
NEUTRINO Ghostly particle that barely interacts
MAGNETAR Neutron star with the strongest field
GANYMEDE Largest moon of any planet
CALLISTO Heavily cratered moon of Jupiter
MOMENTUM Mass times velocity
VELOCITY Speed with a direction
SOLSTICE Longest or shortest day
HYDROGEN Lightest and most common element
COLLIDER Smashes particle beams together
SUPERNOVA Explosion of a massive star
TELESCOPE Gathers light from far away
SATELLITE Anything that circles a planet
ANDROMEDA Nearest large spiral galaxy
EXOPLANET World around another star
ASTRONAUT Person trained for spaceflight
METEORITE Space rock that landed
RADIATION Energy sent as waves or particles
ACCRETION Growth by gathering matter
ASTRONOMY Study of celestial objects
WAVELENGTH Distance between two crests
ANTIMATTER Same masses, opposite charges
PERIHELION Orbital point nearest the Sun
RELATIVITY Einstein on space and time
CASSIOPEIA Northern constellation shaped like W
BETELGEUSE Red supergiant at Orion's shoulder
SPACECRAFT Vehicle built to leave Earth
"""

    const val NATURE = """
FJORD Sea inlet carved by ice
DELTA River mouth that fans out
RIVER Fresh water bound for sea
OCEAN Covers most of the planet
STORM Violent weather with strong wind
FERN Spore plant with curled fronds
MOSS Soft green carpet on stone
REEF Underwater ridge full of fish
CORAL Tiny animals building stony colonies
CEDAR Fragrant evergreen of Lebanon
BIRCH Tree with papery white bark
MAPLE Its sap becomes syrup
OTTER Sleek river mammal that plays
EAGLE Raptor with a broad wingspan
RAVEN Large, clever black corvid
HERON Wading bird that spears fish
LYNX Wild cat with tufted ears
WOLF Wild ancestor of every dog
MOOSE Largest of the deer
BISON Shaggy giant of the prairie
WHALE Ocean giant that breathes air
TIGER Largest of the striped cats
COBRA Snake that spreads a hood
GECKO Lizard that walks up walls
LOTUS Flower rising from muddy water
TULIP Dutch bulb once wildly traded
DUNE Hill of blown sand
MESA Flat hill with steep sides
LAVA Molten rock above ground
FROST Ice crystals on cold mornings
MARSH Wetland of reeds and grasses
KELP Giant brown seaweed
TIDE Sea level following the Moon
SHALE Rock that splits in layers

TUNDRA Treeless plain over frozen ground
GLACIER Slow river of ice
CANYON Deep gorge cut by water
ORCHID Vast family of showy flowers
FALCON Fastest bird in a dive
LICHEN Fungus and alga living together
BASALT Dark rock from cooled lava
MONSOON Seasonal wind bringing heavy rain
ESTUARY Where river meets the tide
FOREST Land ruled by trees
DESERT Land with almost no rain
VOLCANO Mountain that can erupt
TORNADO Twisting column of violent air
CYCLONE Storm spiralling around low pressure
THUNDER Rumble that follows a flash
PRAIRIE Wide grassland of North America
SAVANNA Tropical grassland with scattered trees
LAGOON Shallow water behind a reef
ISLAND Shore on every side
MEADOW Open field of wild grass
WILLOW Drooping tree beside the water
SPRUCE Conifer with square needles
JUNIPER Shrub whose berries flavour gin
BAMBOO Grass that grows like timber
THISTLE Prickly emblem of Scotland
CACTUS Stores water behind its spines
BADGER Striped digger of deep setts
BEAVER Rodent that builds dams
COYOTE Howling wild dog of America
JAGUAR Largest cat of the Americas
LEOPARD Spotted cat that climbs trees
GAZELLE Swift, slender grassland antelope
DOLPHIN Sea mammal that uses sonar
OCTOPUS Eight arms and three hearts
PENGUIN Bird that swims, never flies
PELICAN Bird with a throat pouch
CICADA Insect that sings all summer
MANTIS Insect that seems to pray
SALMON Swims upstream to spawn
WALRUS Arctic tusker with thick whiskers
GRANITE Speckled rock formed deep underground
QUARTZ Common crystal of silica
GEYSER Hot spring that erupts
PLATEAU High ground with flat top
POLLEN Dust that bees carry

LAVENDER Purple herb prized for scent
MOUNTAIN Taller than any hill
BLIZZARD Blinding snow in fierce wind
WILDFIRE Blaze that races through brush
HEDGEHOG Rolls into a spiny ball
ANTELOPE Fast horned grazer of Africa
ELEPHANT Largest animal on land
SEAHORSE Fish whose males carry eggs
STARFISH Regrows its lost arms
TORTOISE Slow reptile with long life
WATERFALL River dropping off a ledge
AVALANCHE Snow rushing down a slope
HURRICANE Atlantic storm with an eye
LIGHTNING Spark between cloud and ground
CROCODILE Armoured ambush hunter of rivers
CHAMELEON Lizard that changes colour
BUTTERFLY What a caterpillar becomes
DRAGONFLY Four wings hunting over ponds
JELLYFISH Drifting stinger without a brain
ALBATROSS Seabird with the widest wings
SANDSTONE Rock of cemented grains
LIMESTONE Rock made of ancient shells
EVERGREEN Keeps its leaves all winter
DANDELION Yellow weed with blowable seeds
SUNFLOWER Tall bloom packed with seeds
WOLVERINE Fierce cousin of the weasel
PORCUPINE Rodent armed with quills
PENINSULA Land nearly ringed by water
RAINFOREST Wettest and richest woodland
WOODPECKER Bird that drums on trunks
KINGFISHER Bright bird diving for minnows
STALACTITE Hangs from a cave ceiling
EUCALYPTUS Tree whose leaves feed koalas
"""

    const val PHILOSOPHY = """
AXIOM Taken as true without proof
STOIC Unmoved by pleasure or pain
CANON Works accepted as essential
MAXIM Short rule of conduct
IRONY Words that mean their opposite
LOGIC Study of valid inference
ETHOS Appeal to the speaker's character
LOGOS Appeal to reason
PLATO Founded the Academy in Athens
HUME Scottish doubter of causation
KANT Author of the categorical imperative
LOCKE Called the mind white paper
CAMUS Imagined Sisyphus happy
TRUTH What every honest claim seeks
DOUBT Where Descartes began
MIND What does your thinking
SOUL Immaterial part of a person
LIAR Speaker in a famous paradox
DOGMA Belief held beyond question
CREED Formal statement of belief
FABLE Animal tale with a moral
VERSE Writing with metre
PROSE Ordinary writing without metre
TROPE Familiar figure or device
ESSAY Short piece arguing a point
ELEGY Poem mourning the dead
HAIKU Japanese poem of seventeen syllables
EPIC Long poem about heroes
LEMMA Stepping stone to a theorem
PROOF Argument that settles the matter
THEME Idea running through a work
MOTIF Element that keeps recurring
KARMA Deeds that return to you

ETHICS Study of right and wrong
MYTHOS Shared stories of a culture
REASON Faculty that weighs arguments
POETICS Aristotle on drama
PARADOX Seems to contradict itself
THESIS Claim an essay defends
VIRTUE Excellence of character
JUSTICE Giving each their due
WISDOM Knowing what truly matters
DUALISM Mind and body as separate
REALISM Things exist without observers
EMPATHY Feeling what another feels
FREEDOM Power to choose otherwise
PREMISE Statement an argument starts from
FALLACY Error in an argument
ANALOGY Reasoning from a similar case
PATHOS Appeal to the emotions
SATIRE Mockery that aims at vice
SONNET Fourteen lines, often about love
TRAGEDY Drama where the hero falls
COMEDY Drama that ends happily
ORATOR Skilled public speaker
SOPHIST Paid teacher in ancient Athens
SKEPTIC Withholds belief without evidence
SENECA Stoic who tutored Nero
SPINOZA Dutch lens grinder and rationalist
HOBBES Wrote Leviathan in 1651
SARTRE Said existence precedes essence
UTOPIA Thomas More's perfect island
EPIGRAM Brief and witty remark
PROVERB Traditional saying with advice
PARABLE Story that teaches by comparison
SIMILE Comparison using like or as
STANZA Group of lines in poetry
MEMOIR Author's account of life
NOVELLA Longer than a short story
ESSENCE What makes a thing itself
QUALIA How experience feels from inside
CONCEPT Mental category for things
THEORY Explanation that survives testing
HUBRIS Pride before the fall

NIHILISM Belief that nothing matters
ALTRUISM Acting for the good of others
FATALISM Nothing you do changes outcomes
METAPHOR Calling one thing another
ALLEGORY Tale with a hidden meaning
RHETORIC Art of persuasion
DIALOGUE Conversation as literary form
APHORISM Insight in one sharp sentence
NARRATOR Voice that tells the story
SOCRATES Questioner who drank hemlock
ARGUMENT Reasons offered for a claim
EPILOGUE Section after the story ends
PROLOGUE Section before the story starts
HEDONISM Pleasure as the highest good
HUMANISM Puts people at the centre
ONTOLOGY Study of what exists
ARISTOTLE Tutor of Alexander the Great
DESCARTES Thinks, therefore he is
NIETZSCHE Wrote Thus Spoke Zarathustra
CONFUCIUS Chinese sage of the Analects
CATHARSIS Emotional release through drama
SYLLOGISM Two premises and a conclusion
SOLILOQUY Thoughts spoken alone on stage
HYPERBOLE Exaggeration for effect
EUPHEMISM Soft word for something harsh
DIALECTIC Progress through opposing ideas
INDUCTION From cases to general rules
DEDUCTION From general rules to cases
ABSURDISM Camus on life without meaning
TAUTOLOGY Saying the same thing twice
PYTHAGORAS Linked number and harmony
EMPIRICISM Knowledge comes from the senses
PRAGMATISM Judges ideas by their results
AESTHETICS Philosophy of beauty and art
CONSCIENCE Inner sense of right
"""

    const val ARCANA = """
RUNES Letters carved by Norse hands
SIGIL Symbol charged with magic
DRUID Celtic priest of the oaks
WITCH Brews potions, rides a broom
ELVES Pointed ears and long lives
DWARF Bearded miner of legend
GNOME Tiny guardian of the garden
TROLL Lurks under the bridge
GHOUL Eater of the dead
ANGEL Winged messenger of heaven
MAGIC Power beyond natural law
SPELL Words that work wonders
CURSE Harm cast with words
CHARM Trinket that brings luck
TAROT Deck that tells fortunes
OMEN Sign of things to come
RUBY Red variety of corundum
OPAL Gem that flashes every colour
JADE Green stone of imperial China
ONYX Black banded chalcedony
TOPAZ Golden birthstone of November
PEARL Gem grown by an oyster
AMBER Fossil resin of ancient trees
SWORD Knight's blade with a hilt
CROWN Gold ring for royal heads
CRYPT Burial vault beneath a church
TOTEM Carved emblem of a clan
QUEST Long journey with a goal
ANVIL Block a smith hammers on
WAND Stick that casts enchantments
GRAIL Cup sought by Arthur's knights
HYDRA Cut one head, two grow
GOLEM Clay servant brought to life
ODIN Traded an eye for wisdom
LOKI Norse trickster god
ZEUS Ruler of Mount Olympus
ATLAS Condemned to hold the sky

ORACLE Speaks for the gods
CHALICE Ceremonial drinking cup
CITADEL Fortress above the city
AETHER Fifth element of the ancients
GARNET Deep red January birthstone
WYVERN Dragon with only two legs
BASTION Stronghold jutting from a wall
DRAGON Scaled beast guarding treasure
PHOENIX Bird reborn from its ashes
GRIFFIN Half eagle, half lion
UNICORN Horse with a spiral horn
KRAKEN Tentacled sinker of ships
CHIMERA Lion, goat and serpent
CENTAUR Half human, half horse
CYCLOPS Giant with one eye
MERMAID Woman with a fish tail
GOBLIN Small, greedy cave dweller
VAMPIRE Thirsts for blood at night
WIZARD Robe, staff and pointed hat
WARLOCK Bound by a dark pact
PALADIN Holy knight sworn to justice
AMULET Worn to ward off evil
POTION Drink with strange effects
ELIXIR Drink granting endless life
SCROLL Rolled parchment holding secrets
DUNGEON Dark cells below the castle
CASTLE Stone home of a lord
TEMPLE House built for a god
EMERALD Green variety of beryl
DIAMOND Hardest natural gem
PERIDOT Olive green August birthstone
MEDUSA Her gaze turned men to stone
PEGASUS Winged horse of myth
ANUBIS Jackal headed god of Egypt
AVALON Island where Arthur rests
MERLIN Arthur's wizard and tutor
CAMELOT Arthur's legendary court
ALCHEMY Turning lead into gold
SPHINX Asks riddles outside Thebes
BANSHEE Her wail foretells death

OBSIDIAN Volcanic glass with razor edges
BASILISK Serpent that kills by looking
MINOTAUR Bull headed captive of Crete
TALISMAN Object carrying protective power
GRIMOIRE Book of spells
AMETHYST Purple variety of quartz
CAULDRON Pot for bubbling brews
GAUNTLET Armoured glove thrown in challenge
VALKYRIE Chooses the slain for Odin
SAPPHIRE Blue sister of the ruby
SORCERER Wields magic from within
WEREWOLF Changes under a full moon
TREASURE Buried where X marks
CATACOMB Tunnels lined with the dead
PROPHECY Future told in advance
SCIMITAR Curved blade of the East
GARGOYLE Stone waterspout with a face
RAGNAROK Doom of the Norse gods
MOONSTONE Feldspar with a milky glow
TURQUOISE Blue green desert gemstone
ALCHEMIST Seeker of the philosopher's stone
LABYRINTH Maze that held the Minotaur
EXCALIBUR Arthur's legendary blade
LEVIATHAN Biblical monster of the deep
PENTAGRAM Five pointed star
PARCHMENT Animal skin for writing
YGGDRASIL Ash tree joining nine worlds
NECROMANCY Raising and questioning the dead
BLACKSMITH Shapes hot iron by hand
APPARITION Ghostly sight, soon gone
BROADSWORD Wide two edged blade
"""

    const val EVERYDAY = """
BRASS Alloy of copper and zinc
CLOCK Has hands but no arms
CHAIR Seat with a back
TABLE Four legs and a top
SPOON Stirs your morning coffee
KNIFE Kitchen tool with an edge
PLATE Flat dish for dinner
GLASS Melted sand you drink from
TOWEL Dries you after showering
BRUSH Bristles on a handle
SOAP Makes grease wash away
LAMP Lights up a dark desk
COIN Small round metal money
PAPER Made from wood pulp
STAMP Pays for a letter
COAT Worn outside in winter
SCARF Wraps around your neck
GLOVE Keeps five fingers warm
BOOT Tall shoe for mud
LINEN Cloth woven from flax
DENIM Sturdy blue cloth of jeans
WOOL Fleece spun into yarn
ROPE Twisted strands for tying
TENT Portable home for campers
KITE Flies on a string
DRUM Struck to keep the beat
PIANO Has eighty eight keys
BREAD Flour, water, yeast and heat
HONEY Sweet work of bees
SHELF Holds books on the wall
RAZOR Blade for a close shave
WHEEL Rolls under every cart

LANTERN Portable light with a handle
COMPASS Needle that finds north
VELVET Soft fabric with short pile
HAMMOCK Bed slung between two trees
MARBLE Veined stone, polished smooth
THERMOS Keeps coffee hot for hours
KETTLE Whistles when water boils
CANDLE Wax around a wick
PENCIL Graphite inside a wooden stick
TEAPOT Short, stout and pouring
MIRROR Shows you yourself
PILLOW Soft place for your head
BLANKET Warm cover for the couch
CURTAIN Drawn across a window
CARPET Soft covering for floors
WINDOW Opening that lets light in
LADDER Rungs between two rails
HAMMER Drives nails home
BUCKET Carries water by its handle
BASKET Woven container for picnics
BOTTLE Narrow neck and a cap
BUTTON Small disc fastening a shirt
ZIPPER Interlocking teeth on a jacket
LEATHER Tanned animal hide
COTTON Fluffy fibre from a boll
NEEDLE Has an eye, cannot see
TOASTER Browns bread, then pops
COFFEE Roasted beans, hot water
PEPPER Partner of salt
BUTTER Churned from cream
PANCAKE Flat breakfast with syrup
GUITAR Six strings and a body
VIOLIN Four strings and a bow
TRUMPET Horn with three valves
CAMERA Catches light to keep moments
WALLET Folds around your cash
BICYCLE Two wheels, two pedals
DRAWER Slides out of a desk
CHIMNEY Lets smoke leave the house
NAPKIN Cloth for wiping your mouth

UMBRELLA Portable roof for rain
SCISSORS Two blades and one pivot
SANDWICH Filling between two slices
NOTEBOOK Blank pages bound together
WARDROBE Tall cupboard for clothes
CALENDAR Twelve pages for one year
ENVELOPE Paper sleeve for a letter
SUITCASE Packed before every trip
BACKPACK Bag worn on both shoulders
DOORBELL Rings when guests arrive
TROUSERS One garment for two legs
ARMCHAIR Comfortable seat for one
CORKSCREW Opens a wine bottle
TELEPHONE Bell's invention of 1876
MICROWAVE Reheats leftovers in minutes
FIREPLACE Hearth that warms a room
HOURGLASS Sand that measures time
STAIRCASE Steps between two floors
CHOCOLATE Sweet made from cacao beans
CROISSANT Buttery crescent from the bakery
MARMALADE Bitter orange spread
SAXOPHONE Brass body with a reed
HARMONICA Pocket instrument you breathe through
NEWSPAPER Yesterday's events, folded
BOOKSHELF Where novels stand in line
TOOTHBRUSH Used twice daily with paste
TYPEWRITER Keys that hammer ink
SPECTACLES Lenses resting on your nose
FLASHLIGHT Pocket beam for dark places
HEADPHONES Music for your ears only
DICTIONARY Defines every word inside
SKATEBOARD Deck with four small wheels
"""
}
