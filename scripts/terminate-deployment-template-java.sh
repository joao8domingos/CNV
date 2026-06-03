#!/bin/bash
source config.sh

echo "Deleting DynamoDB tables..."
for table in CNV-Metrics-Fractals CNV-Metrics-GrayScott CNV-Metrics-DNA \
             CNV-TrainingBase-Fractals CNV-TrainingBase-GrayScott-NoStop \
             CNV-TrainingBase-GrayScott-Stop CNV-TrainingBase-DNA; do
    aws dynamodb delete-table --table-name $table 2>/dev/null
    echo "Deleted $table"
done

echo "Terminating LB instance..."
if [ -f lb-instance.id ]; then
    aws ec2 terminate-instances --instance-ids $(cat lb-instance.id) 2>/dev/null
    aws ec2 wait instance-terminated --instance-ids $(cat lb-instance.id)
    echo "LB instance terminated."
    rm -f lb-instance.id lb-instance.dns
fi

echo "Terminating any remaining worker instances..."
aws ec2 describe-instances \
    --filters "Name=image-id,Values=$(cat image.id)" \
              "Name=instance-state-name,Values=running,pending,stopping,stopped" \
    --query "Reservations[].Instances[].InstanceId" \
    --output text | tr '\t' '\n' | while read id; do
        aws ec2 terminate-instances --instance-ids $id 2>/dev/null
        echo "Terminated worker $id"
done

echo "All resources deleted."