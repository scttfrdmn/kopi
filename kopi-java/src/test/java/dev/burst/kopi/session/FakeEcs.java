package dev.burst.kopi.session;

import software.amazon.awssdk.services.ecs.EcsClient;
import software.amazon.awssdk.services.ecs.model.Container;
import software.amazon.awssdk.services.ecs.model.ContainerDefinition;
import software.amazon.awssdk.services.ecs.model.ContainerOverride;
import software.amazon.awssdk.services.ecs.model.DeregisterTaskDefinitionRequest;
import software.amazon.awssdk.services.ecs.model.DeregisterTaskDefinitionResponse;
import software.amazon.awssdk.services.ecs.model.DescribeTasksRequest;
import software.amazon.awssdk.services.ecs.model.DescribeTasksResponse;
import software.amazon.awssdk.services.ecs.model.DesiredStatus;
import software.amazon.awssdk.services.ecs.model.EcsException;
import software.amazon.awssdk.services.ecs.model.KeyValuePair;
import software.amazon.awssdk.services.ecs.model.ListTasksRequest;
import software.amazon.awssdk.services.ecs.model.ListTasksResponse;
import software.amazon.awssdk.services.ecs.model.RegisterTaskDefinitionRequest;
import software.amazon.awssdk.services.ecs.model.RegisterTaskDefinitionResponse;
import software.amazon.awssdk.services.ecs.model.RunTaskRequest;
import software.amazon.awssdk.services.ecs.model.RunTaskResponse;
import software.amazon.awssdk.services.ecs.model.Task;
import software.amazon.awssdk.services.ecs.model.TaskDefinition;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * In-memory ECS for the operations kopi uses. {@link #behavior} decides what a
 * launched task does; by default it is a no-op (the task keeps running).
 */
public final class FakeEcs implements EcsClient {

    /** What a launched task does. {@code env} merges the task definition and overrides. */
    public interface Behavior {
        void onRun(FakeEcs ecs, String taskArn, String burstTaskId, Map<String, String> env);
    }

    public final List<RegisterTaskDefinitionRequest> registered = new CopyOnWriteArrayList<>();
    public final List<RunTaskRequest> runs = new CopyOnWriteArrayList<>();
    public final List<String> deregistered = new CopyOnWriteArrayList<>();
    public final List<ListTasksRequest> lists = new CopyOnWriteArrayList<>();
    public volatile Behavior behavior = (ecs, arn, tid, env) -> {};
    /** When set, ListTasks fails as it does without ecs:ListTasks. */
    public volatile boolean denyList;

    private final Map<String, Task> tasks = new LinkedHashMap<>();
    private final Map<String, String> familyOfTask = new HashMap<>();
    private final Map<String, Map<String, String>> envOfTaskDef = new HashMap<>();
    private int next;

    @Override
    public String serviceName() {
        return "ecs";
    }

    @Override
    public void close() {}

    @Override
    public synchronized RegisterTaskDefinitionResponse registerTaskDefinition(RegisterTaskDefinitionRequest req) {
        registered.add(req);
        String arn = "arn:aws:ecs:us-east-1:123456789012:task-definition/" + req.family() + ":1";
        Map<String, String> env = new HashMap<>();
        for (ContainerDefinition cd : req.containerDefinitions()) {
            for (KeyValuePair kv : cd.environment()) env.put(kv.name(), kv.value());
        }
        envOfTaskDef.put(arn, env);
        return RegisterTaskDefinitionResponse.builder()
                .taskDefinition(TaskDefinition.builder().taskDefinitionArn(arn).family(req.family()).build())
                .build();
    }

    @Override
    public RunTaskResponse runTask(RunTaskRequest req) {
        String arn;
        String burstTaskId = null;
        Map<String, String> env;
        synchronized (this) {
            runs.add(req);
            arn = "arn:aws:ecs:us-east-1:123456789012:task/burst-cluster/t" + (next++);
            env = new HashMap<>(envOfTaskDef.getOrDefault(req.taskDefinition(), Map.of()));
            for (ContainerOverride co : req.overrides().containerOverrides()) {
                for (KeyValuePair kv : co.environment()) env.put(kv.name(), kv.value());
            }
            burstTaskId = env.get("BURST_TASK_ID");
            String family = req.taskDefinition().replaceAll(".*task-definition/", "").replaceAll(":\\d+$", "");
            familyOfTask.put(arn, family);
            tasks.put(arn, Task.builder()
                    .taskArn(arn)
                    .taskDefinitionArn(req.taskDefinition())
                    .lastStatus("RUNNING")
                    .overrides(req.overrides())
                    .build());
        }
        behavior.onRun(this, arn, burstTaskId, env);
        synchronized (this) {
            return RunTaskResponse.builder().tasks(tasks.get(arn)).build();
        }
    }

    /** Marks a task stopped, as ECS does when its essential container exits or is killed. */
    public synchronized void stop(String arn, String containerReason, Integer exitCode, String stoppedReason) {
        Task t = tasks.get(arn);
        tasks.put(arn, t.toBuilder()
                .lastStatus("STOPPED")
                .stoppedReason(stoppedReason)
                .containers(Container.builder().name("worker").reason(containerReason).exitCode(exitCode).build())
                .build());
    }

    @Override
    public synchronized ListTasksResponse listTasks(ListTasksRequest req) {
        lists.add(req);
        if (denyList) {
            throw (EcsException) EcsException.builder()
                    .message("User is not authorized to perform: ecs:ListTasks")
                    .statusCode(400)
                    .build();
        }
        List<String> match = new ArrayList<>();
        for (Task t : tasks.values()) {
            if (!req.family().equals(familyOfTask.get(t.taskArn()))) continue;
            boolean stopped = "STOPPED".equals(t.lastStatus());
            if ((req.desiredStatus() == DesiredStatus.STOPPED) == stopped) match.add(t.taskArn());
        }
        // Page two at a time so callers must follow nextToken.
        int from = req.nextToken() == null ? 0 : Integer.parseInt(req.nextToken());
        int to = Math.min(from + 2, match.size());
        return ListTasksResponse.builder()
                .taskArns(match.subList(from, to))
                .nextToken(to < match.size() ? String.valueOf(to) : null)
                .build();
    }

    @Override
    public synchronized DescribeTasksResponse describeTasks(DescribeTasksRequest req) {
        List<Task> out = new ArrayList<>();
        for (String arn : req.tasks()) {
            if (tasks.containsKey(arn)) out.add(tasks.get(arn));
        }
        return DescribeTasksResponse.builder().tasks(out).build();
    }

    @Override
    public DeregisterTaskDefinitionResponse deregisterTaskDefinition(DeregisterTaskDefinitionRequest req) {
        deregistered.add(req.taskDefinition());
        return DeregisterTaskDefinitionResponse.builder().build();
    }

    /** The static environment of the last registered task definition. */
    public Map<String, String> lastTaskDefinitionEnv() {
        RegisterTaskDefinitionRequest req = registered.get(registered.size() - 1);
        Map<String, String> env = new HashMap<>();
        for (KeyValuePair kv : req.containerDefinitions().get(0).environment()) env.put(kv.name(), kv.value());
        return env;
    }
}
