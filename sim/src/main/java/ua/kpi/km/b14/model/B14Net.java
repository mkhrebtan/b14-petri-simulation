package ua.kpi.km.b14.model;

import java.util.EnumMap;
import java.util.Map;
import java.util.random.RandomGenerator;

import ua.kpi.km.b14.petri.Delay;
import ua.kpi.km.b14.petri.PetriNetBuilder;
import ua.kpi.km.b14.petri.StochasticTransition;
import ua.stetsenkoinna.petriobj.PetriNet;
import ua.stetsenkoinna.petriobj.PetriP;

/**
 * Стохастична мережа Петрі системи B14 (рисунок 2.1, табл. 2.1–2.3), побудована з елементів
 * ядра {@code petri-math}, з типізованим доступом до них. Назви позицій і переходів збігаються
 * з {@code model/B14.pnml} та текстом Р2.
 */
public final class B14Net {

    public static final String MEMORY = "Mem";
    /** Елементи варіанта з резервуванням пам'яті для C (додаткова стратегія управління, розділ 5). */
    public static final String RESERVED = "RC";
    public static final String RESERVE_C = "ResC";

    private final PetriNet net;
    private final Map<TaskType, PetriP> queues = new EnumMap<>(TaskType.class);
    private final Map<TaskType, StochasticTransition> arrivals = new EnumMap<>(TaskType.class);
    private final Map<TaskType, StochasticTransition> services = new EnumMap<>(TaskType.class);
    private final PetriP memory;
    /** Резерв пам'яті RC і перехід ResC — лише у варіанті з резервуванням, інакше null. */
    private final PetriP reserved;
    private final StochasticTransition reservation;
    private final int memoryCapacity;

    private B14Net(ModelParameters parameters, RandomGenerator random) {
        Strategy strategy = parameters.strategy();
        memoryCapacity = parameters.memory();
        PetriNetBuilder builder = new PetriNetBuilder("B14 " + strategy, random);

        for (TaskType type : TaskType.values()) {
            double rate = parameters.arrivalRate(type);
            // Потік із λ_i = 0 вимкнено: умова роботи джерела Gen_i без маркера.
            PetriP source = builder.place("Gen" + type, rate > 0 ? 1 : 0);
            PetriP queue = builder.place(queueName(type), 0);
            Delay interArrival = rate > 0 ? Delay.exponential(1.0 / rate) : Delay.constant(0);
            arrivals.put(type, builder.transition(arrivalName(type)).delay(interArrival)
                    .input(source).output(source).output(queue).add());
            queues.put(type, queue);
        }
        memory = builder.place(MEMORY, memoryCapacity);

        if (parameters.reservation()) {
            // Розділ 5: поки C чекає, кожна вільна одиниця пам'яті переходить у резерв RC
            // (ResC з пріоритетом r_C, інформаційна дуга з QC); Serv_C бере пам'ять лише з RC.
            reserved = builder.place(RESERVED, 0);
            reservation = builder.transition(RESERVE_C).delay(Delay.constant(0))
                    .priority(strategy.priority(TaskType.C))
                    .informationalInput(queues.get(TaskType.C), 1)
                    .input(memory).output(reserved).add();
        } else {
            reserved = null;
            reservation = null;
        }

        for (TaskType type : TaskType.values()) {
            PetriP done = builder.place("Out" + type, 0);
            boolean fromReserve = type == TaskType.C && reserved != null;
            PetriP resource = fromReserve ? reserved : memory;
            int v = type.memoryDemand();
            int priority = fromReserve ? 0 : strategy.priority(type);
            services.put(type, builder.transition(serviceName(type))
                    .delay(Delay.exponential(parameters.meanServiceTime(type)))
                    .priority(priority).probability(strategy.launchProbability(type))
                    .input(queues.get(type)).input(resource, v)
                    .output(memory, v).output(done).add());
        }
        net = builder.build();
    }

    /**
     * @param random генератор прогону: з нього переходи генерують затримки
     */
    public static B14Net create(ModelParameters parameters, RandomGenerator random) {
        return new B14Net(parameters, random);
    }

    public static String queueName(TaskType type) {
        return "Q" + type;
    }

    public static String arrivalName(TaskType type) {
        return "Arr" + type;
    }

    public static String serviceName(TaskType type) {
        return "Serv" + type;
    }

    public PetriNet petriNet() {
        return net;
    }

    public PetriP queue(TaskType type) {
        return queues.get(type);
    }

    public StochasticTransition arrival(TaskType type) {
        return arrivals.get(type);
    }

    public StochasticTransition service(TaskType type) {
        return services.get(type);
    }

    public PetriP memory() {
        return memory;
    }

    /** Резерв пам'яті RC (лише у варіанті з резервуванням, інакше null). */
    public PetriP reserved() {
        return reserved;
    }

    public int memoryCapacity() {
        return memoryCapacity;
    }

    /** Середня за часом частка пам'яті в резерві RC (0 без резервування). */
    public double reservedShare() {
        return reserved == null ? 0 : reserved.getMean() / memoryCapacity;
    }

    /**
     * Ліва частина інваріанту пам'яті (формула 2.1): m_Mem + Σ v_i n_Serv_i
     * (з резервуванням — ще m_RC + n_ResC); має дорівнювати M у будь-який момент.
     */
    public int memoryBalance() {
        int balance = memory.getMark();
        if (reserved != null) {
            balance += reserved.getMark() + reservation.getBuffer();
        }
        for (TaskType type : TaskType.values()) {
            balance += type.memoryDemand() * services.get(type).getBuffer();
        }
        return balance;
    }
}
