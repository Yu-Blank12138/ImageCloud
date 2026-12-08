package com.blank.imagecloud.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 批量导入任务线程池配置。
 *
 * <p>AI 改图已改为定时调度，不再占用独立的业务线程池，这里只保留批量导入使用的线程池。</p>
 */
@Configuration
public class AiTaskExecutorConfig {

    /**
     * 批量导入专用线程池，与请求线程隔离，避免长任务占满 Tomcat 线程。
     *
     * @return 批量导入线程池
     */
    @Bean(name = "imageImportTaskExecutor")
    public ThreadPoolTaskExecutor imageImportTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(20);
        executor.setThreadNamePrefix("image-import-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        return executor;
    }
}
